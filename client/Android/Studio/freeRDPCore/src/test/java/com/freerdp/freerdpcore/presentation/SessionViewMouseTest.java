package com.freerdp.freerdpcore.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * SessionView 对物理鼠标事件的解析（不依赖设备/ROM 的派发差异）：
 *  - 同一物理点击无论骨架是 BUTTON_PRESS/RELEASE 还是 DOWN/UP，都只向会话上报一次
 *  - 键位丢成 0 的 DOWN 也按左键处理（部分 ROM 的 DOWN/UP 不带 buttonState）
 *  - 拖动中途 buttonState 掉成 0 时，移动仍按拖动上报
 *  - hover 离开 / 窗口失焦后补发抬起，不会卡键
 *  - 物理滚轮方向：AXIS_VSCROLL > 0（向上）→ onSessionViewScroll(false)（RDP 向上）
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SessionViewMouseTest implements SessionView.SessionViewListener
{
	private SessionView view;
	private final List<String> calls = new ArrayList<>();

	@Before public void setUp()
	{
		Context context = RuntimeEnvironment.getApplication();
		view = new SessionView(context);
		view.setSessionViewListener(this);
	}

	// ---------------- 事件构造 ----------------

	private static MotionEvent mouse(int action, int actionButton, int buttonState, float x, float y)
	{
		int encoded = action;
		if (action == MotionEvent.ACTION_BUTTON_PRESS ||
		    action == MotionEvent.ACTION_BUTTON_RELEASE)
			encoded = action | ((actionButton & 0xff) << MotionEvent.ACTION_POINTER_INDEX_SHIFT);

		MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
		props[0] = new MotionEvent.PointerProperties();
		props[0].id = 0;
		props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
		MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
		coords[0] = new MotionEvent.PointerCoords();
		coords[0].x = x;
		coords[0].y = y;
		coords[0].pressure = 1f;
		coords[0].size = 1f;

		MotionEvent ev = MotionEvent.obtain(0, 10, encoded, 1, props, coords, 0, buttonState, 1f, 1f,
		                                    0, 0, InputDevice.SOURCE_MOUSE, 0);
		assertEquals(action, ev.getActionMasked());
		if (action == MotionEvent.ACTION_BUTTON_PRESS ||
		    action == MotionEvent.ACTION_BUTTON_RELEASE)
		{
			// Robolectric 的 MotionEvent 不会从 action 高位解出 actionButton，手动补上
			setActionButton(ev, actionButton);
			assertEquals("测试事件构造失败：actionButton 未生效", actionButton,
			             ev.getActionButton());
		}
		return ev;
	}

	private static void setActionButton(MotionEvent ev, int button)
	{
		try
		{
			java.lang.reflect.Method m =
			    MotionEvent.class.getDeclaredMethod("setActionButton", int.class);
			m.setAccessible(true);
			m.invoke(ev, button);
		}
		catch (Exception e)
		{
			throw new AssertionError("Robolectric 下无法设置 actionButton", e);
		}
	}

	private void touch(int action, int actionButton, int buttonState, float x, float y)
	{
		MotionEvent ev = mouse(action, actionButton, buttonState, x, y);
		try
		{
			view.onTouchEvent(ev);
		}
		finally
		{
			ev.recycle();
		}
	}

	private void generic(int action, int actionButton, int buttonState, float x, float y)
	{
		MotionEvent ev = mouse(action, actionButton, buttonState, x, y);
		try
		{
			view.onGenericMotionEvent(ev);
		}
		finally
		{
			ev.recycle();
		}
	}

	// ---------------- 用例 ----------------

	@Test public void realDeviceSequenceButtonPressThenDownIsReportedOnce()
	{
		// 真机实测顺序（Android 14 CursorInputMapper）：DOWN → BUTTON_PRESS → BUTTON_RELEASE → UP
		touch(MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY, 120, 80);
		generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY,
		        MotionEvent.BUTTON_PRIMARY, 120, 80);
		generic(MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_PRIMARY, 0, 120, 80);
		touch(MotionEvent.ACTION_UP, 0, 0, 120, 80);

		assertEquals(Arrays.asList("begin", "left:true@120,80", "left:false@120,80", "end"), calls);
	}

	@Test public void buttonPressFirstThenDownIsReportedOnce()
	{
		generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY,
		        MotionEvent.BUTTON_PRIMARY, 30, 40);
		touch(MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY, 30, 40);
		touch(MotionEvent.ACTION_UP, 0, 0, 30, 40);
		generic(MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_PRIMARY, 0, 30, 40);

		assertEquals(Arrays.asList("begin", "left:true@30,40", "left:false@30,40", "end"), calls);
	}

	@Test public void rightAndMiddleButtonsAreReportedSeparately()
	{
		touch(MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_SECONDARY, 10, 20);
		touch(MotionEvent.ACTION_UP, 0, 0, 10, 20);
		generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_TERTIARY,
		        MotionEvent.BUTTON_TERTIARY, 50, 60);
		generic(MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_TERTIARY, 0, 50, 60);

		assertEquals(Arrays.asList("begin", "right:true@10,20", "right:false@10,20", "end", "begin",
		                           "middle:true@50,60", "middle:false@50,60", "end"),
		             calls);
	}

	/** 有些 ROM 的 DOWN/UP 两个通道都不带键位（buttonState=0、actionButton=0），至少当左键处理。 */
	@Test public void downWithoutAnyButtonInfoFallsBackToPrimary()
	{
		touch(MotionEvent.ACTION_DOWN, 0, 0, 70, 90);
		touch(MotionEvent.ACTION_UP, 0, 0, 70, 90);

		assertEquals(Arrays.asList("begin", "left:true@70,90", "left:false@70,90", "end"), calls);
	}

	/** ACTION_BUTTON_PRESS/RELEASE 里 actionButton 丢了，键位只在 buttonState 里。 */
	@Test public void buttonEventsWithoutActionButtonUseButtonState()
	{
		generic(MotionEvent.ACTION_BUTTON_PRESS, 0, MotionEvent.BUTTON_SECONDARY, 11, 22);
		generic(MotionEvent.ACTION_BUTTON_RELEASE, 0, 0, 11, 22);

		assertEquals(Arrays.asList("begin", "right:true@11,22", "right:false@11,22", "end"), calls);
	}

	@Test public void dragReportsMovesEvenIfButtonStateDropsToZero()
	{
		touch(MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY, 10, 10);
		// 拖动中途 ROM 把 buttonState 掉成 0：仍按"键按着"处理
		touch(MotionEvent.ACTION_MOVE, 0, 0, 60, 40);
		touch(MotionEvent.ACTION_MOVE, 0, MotionEvent.BUTTON_PRIMARY, 90, 70);
		touch(MotionEvent.ACTION_UP, 0, 0, 90, 70);

		assertEquals(Arrays.asList("begin", "left:true@10,10", "move@60,40", "move@90,70",
		                           "left:false@90,70", "end"),
		             calls);
	}

	/** 没按键的悬停移动不应该被当成拖动。 */
	@Test public void hoverMoveWithoutButtonIsNotTreatedAsDrag()
	{
		touch(MotionEvent.ACTION_MOVE, 0, 0, 60, 40);
		assertTrue(calls.isEmpty());
	}

	@Test public void hoverExitReleasesStuckButton()
	{
		touch(MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY, 10, 10);
		calls.clear();

		MotionEvent exit = mouse(MotionEvent.ACTION_HOVER_EXIT, 0, 0, 15, 15);
		view.onHoverEvent(exit);
		exit.recycle();

		assertEquals(Arrays.asList("left:false@10,10", "end"), calls);
	}

	@Test public void releaseMouseButtonsReleasesEverything()
	{
		generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY,
		        MotionEvent.BUTTON_PRIMARY, 10, 10);
		generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_SECONDARY,
		        MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY, 10, 10);
		calls.clear();

		view.releaseMouseButtons();

		assertEquals(Arrays.asList("left:false@10,10", "right:false@10,10", "end"), calls);
	}

	/**
	 * 物理滚轮：AXIS_VSCROLL +1（向上）→ onSessionViewScroll(true)，
	 * AXIS_HSCROLL +1（向右）→ onSessionViewHScroll(true)。
	 * 布尔参数就是回调收到的原始值，这里不做二次解释（最终线上值见 SessionInputManagerMouseTest）。
	 */
	/** 指针已捕获（相对模式）时必须忽略绝对坐标 hover，否则光标会被系统坐标来回拽跳。 */
	@Test public void hoverMoveIsIgnoredWhilePointerCaptured()
	{
		view.onPointerCaptureChange(true);
		calls.clear();
		MotionEvent hover = mouse(MotionEvent.ACTION_HOVER_MOVE, 0, 0, 40f, 60f);
		view.onHoverEvent(hover);
		hover.recycle();
		assertTrue("捕获期间 hover 不能移动远端光标", calls.isEmpty());
	}

	@Test public void physicalWheelAxesAreForwardedWithAndroidSigns()
	{
		MotionEvent up = scrollEvent(1f, 0f);
		view.onGenericMotionEvent(up);
		up.recycle();
		MotionEvent down = scrollEvent(-1f, 0f);
		view.onGenericMotionEvent(down);
		down.recycle();
		MotionEvent right = scrollEvent(0f, 1f);
		view.onGenericMotionEvent(right);
		right.recycle();
		MotionEvent left = scrollEvent(0f, -1f);
		view.onGenericMotionEvent(left);
		left.recycle();

		assertEquals(Arrays.asList("vscroll:true", "vscroll:false", "hscroll:true",
		                           "hscroll:false"),
		             calls);
	}

	/** 最近点击点 / 远端光标位置换算成本地 y（随缩放变化），供输入法弹出时定位画面。 */
	@Test public void lastClickAndPointerViewYFollowRemoteCoordsAndZoom()
	{
		assertEquals("没点过应为 -1", -1f, view.getLastClickViewY(), 0.01f);
		assertEquals("没有光标位置应为 -1", -1f, view.getPointerViewY(), 0.01f);

		view.setLastClickRemotePosition(100f, 200f);
		assertEquals(200f, view.getLastClickViewY(), 0.01f);

		MotionEvent hover = mouse(MotionEvent.ACTION_HOVER_MOVE, 0, 0, 40f, 60f);
		view.onHoverEvent(hover);
		hover.recycle();
		assertEquals("悬停位置同步为当前指针 y", 60f, view.getPointerViewY(), 0.01f);

		view.setZoom(0.5f);
		assertEquals("缩放 0.5 后点击点本地 y 减半", 100f, view.getLastClickViewY(), 0.01f);
		assertEquals("缩放 0.5 后指针本地 y 减半", 30f, view.getPointerViewY(), 0.01f);
	}

	// ---------------- 辅助 ----------------

	private static MotionEvent scrollEvent(float vScroll, float hScroll)
	{
		MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
		props[0] = new MotionEvent.PointerProperties();
		props[0].id = 0;
		props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
		MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
		coords[0] = new MotionEvent.PointerCoords();
		coords[0].x = 50;
		coords[0].y = 50;
		coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
		coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
		return MotionEvent.obtain(0, 10, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f,
		                          0, 0, InputDevice.SOURCE_MOUSE, 0);
	}

	@Override public void onSessionViewMouseActivity()
	{
		// 光标交接回调，不影响事件上报序列
	}

	@Override public void onSessionViewPointerCapture(boolean captured)
	{
	}

	@Override public void onSessionViewBeginTouch()
	{
		calls.add("begin");
	}

	@Override public void onSessionViewEndTouch()
	{
		calls.add("end");
	}

	@Override public void onSessionViewLeftTouch(int x, int y, boolean down)
	{
		calls.add("left:" + down + "@" + x + "," + y);
	}

	@Override public void onSessionViewMiddleTouch(int x, int y, boolean down)
	{
		calls.add("middle:" + down + "@" + x + "," + y);
	}

	@Override public void onSessionViewRightTouch(int x, int y, boolean down)
	{
		calls.add("right:" + down + "@" + x + "," + y);
	}

	@Override public void onSessionViewMove(int x, int y)
	{
		calls.add("abs@" + x + "," + y);
	}

	@Override public void onSessionViewMouseMove(int x, int y)
	{
		calls.add("move@" + x + "," + y);
	}

	@Override public void onSessionViewScroll(boolean down)
	{
		calls.add("vscroll:" + down);
	}

	@Override public void onSessionViewHScroll(boolean right)
	{
		calls.add("hscroll:" + right);
	}

	@Override public void onSessionViewToggleKeyboard()
	{
		calls.add("toggleKeyboard");
	}

	@Override public boolean onSessionViewTapDismissKeyboard()
	{
		return false;
	}
}
