package com.freerdp.freerdpcore.presentation;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;

import com.freerdp.freerdpcore.utils.Mouse;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.List;

/**
 * 物理鼠标在 SessionInputManager 这一层的回归测试：
 *  - 按键事件必须带 MOVE 标志并携带自己的坐标（否则紧跟移动的点击会落在上一个位置）
 *  - 所有坐标夹在远端画面范围内（拖出窗口不会变成 uint16 回绕）
 *  - 滚轮前把节流窗口里待发的位置补发掉；滚轮事件本身不带 MOVE
 *  - 物理滚轮方向：AXIS_VSCROLL > 0（向上）对应 RDP 正数（向上）
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = { ShadowLibFreeRDP.class })
public class SessionInputManagerMouseTest
{
	private static final long INSTANCE = 4242L;
	private static final int REMOTE_W = 200;
	private static final int REMOTE_H = 100;

	private SessionInputManager manager;
	private Context context;
	private List<int[]> events;
	private ScrollView2D scrollView;
	private SessionView sessionView;

	@Before public void setUp()
	{
		context = RuntimeEnvironment.getApplication();
		scrollView = mock(ScrollView2D.class);
		sessionView = mock(SessionView.class);
		TouchPointerView touchPointerView = mock(TouchPointerView.class);
		ExtendedKeyboardView keyboard = mock(ExtendedKeyboardView.class);

		manager = new SessionInputManager(context, scrollView, sessionView, touchPointerView, keyboard);

		ShadowLibFreeRDP.reset();
		events = ShadowLibFreeRDP.events;

		Bitmap bitmap = Bitmap.createBitmap(REMOTE_W, REMOTE_H, Bitmap.Config.ARGB_8888);
		manager.attachSession(INSTANCE, bitmap);
	}

	@After public void tearDown()
	{
		ShadowLibFreeRDP.reset();
	}

	/**
	 * 物理鼠标快速"移动后立刻点击"：节流队列里的旧位置被丢弃，先发一条纯 MOVE 把远端光标
	 * 定位到落点，再发纯按键（按键本身不带 MOVE，兼容不认 MOVE|BUTTON 组合的服务端）。
	 */
	@Test public void clickRightAfterMoveSendsMoveThenPlainButton()
	{
		manager.onSessionViewMouseMove(10, 10); // 第一次立即发送
		manager.onSessionViewMouseMove(180, 70); // 16ms 内，进入节流队列
		manager.onSessionViewLeftTouch(180, 70, true);

		assertEquals("应为：定位 MOVE + 按键，恰好两条（旧排队位置已被取消）", 3, events.size());
		assertArrayEquals(new int[] { 10, 10, Mouse.PTRFLAGS_MOVE }, events.get(0));
		assertArrayEquals("点击前先把远端光标定位到落点", new int[] { 180, 70, Mouse.PTRFLAGS_MOVE },
		                  events.get(1));
		final int[] click = events.get(2);
		assertEquals(180, click[0]);
		assertEquals(70, click[1]);
		assertEquals(Mouse.getLeftButtonEvent(context, true), click[2]);
		assertTrue("按键要有 DOWN 位", (click[2] & Mouse.PTRFLAGS_DOWN) != 0);
		assertEquals("按键不带 MOVE 位", 0, click[2] & Mouse.PTRFLAGS_MOVE);

		// 排队的旧位置已经取消：节流窗口过去后也不会在点击之后再补发一个旧位置
		Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
		assertEquals(3, events.size());
	}

	@Test public void releaseSendsMoveThenPlainButtonWithoutDown()
	{
		manager.onSessionViewRightTouch(150, 60, false);
		assertEquals(2, events.size());
		assertArrayEquals(new int[] { 150, 60, Mouse.PTRFLAGS_MOVE }, events.get(0));
		final int[] ev = events.get(1);
		assertEquals(150, ev[0]);
		assertEquals(60, ev[1]);
		assertEquals(Mouse.getRightButtonEvent(context, false), ev[2]);
		assertEquals("释放事件不能带 DOWN 位", 0, ev[2] & Mouse.PTRFLAGS_DOWN);
		assertEquals("按键不带 MOVE 位", 0, ev[2] & Mouse.PTRFLAGS_MOVE);
	}

	@Test public void allButtonsClampToRemoteBitmap()
	{
		manager.onSessionViewLeftTouch(-50, 500, true);
		manager.onSessionViewRightTouch(999, -3, false);
		manager.onSessionViewMiddleTouch(REMOTE_W, REMOTE_H, true);

		assertEquals("三次按键：每次一条定位 MOVE + 一条按键", 6, events.size());
		assertArrayEquals(new int[] { 0, REMOTE_H - 1, Mouse.PTRFLAGS_MOVE }, events.get(0));
		assertArrayEquals(new int[] { 0, REMOTE_H - 1, Mouse.getLeftButtonEvent(context, true) },
		                  events.get(1));
		assertArrayEquals(new int[] { REMOTE_W - 1, 0, Mouse.PTRFLAGS_MOVE }, events.get(2));
		assertArrayEquals(new int[] { REMOTE_W - 1, 0, Mouse.getRightButtonEvent(context, false) },
		                  events.get(3));
		assertArrayEquals(new int[] { REMOTE_W - 1, REMOTE_H - 1, Mouse.PTRFLAGS_MOVE },
		                  events.get(4));
		assertArrayEquals(new int[] { REMOTE_W - 1, REMOTE_H - 1, Mouse.getMiddleButtonEvent(true) },
		                  events.get(5));
	}

	@Test public void movesAreClampedToo()
	{
		manager.onSessionViewMouseMove(-10, -20);
		manager.onSessionViewMouseMove(9999, 9999); // 16ms 内的第二条先进节流队列
		Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120));

		assertEquals(2, events.size());
		assertArrayEquals(new int[] { 0, 0, Mouse.PTRFLAGS_MOVE }, events.get(0));
		assertArrayEquals(new int[] { REMOTE_W - 1, REMOTE_H - 1, Mouse.PTRFLAGS_MOVE },
		                  events.get(1));
	}

	/** 滚轮：先补发节流中的最后位置，再发不带 MOVE 的滚轮事件。 */
	@Test public void wheelFlushesPendingMoveFirstAndDoesNotCarryMoveFlag()
	{
		manager.onSessionViewMouseMove(10, 10);
		manager.onSessionViewMouseMove(90, 40); // 排队
		manager.onSessionViewScroll(true);

		assertEquals(3, events.size());
		assertArrayEquals(new int[] { 10, 10, Mouse.PTRFLAGS_MOVE }, events.get(0));
		assertArrayEquals("滚轮前应先补发最后的位置", new int[] { 90, 40, Mouse.PTRFLAGS_MOVE },
		                  events.get(1));
		final int wheel = events.get(2)[2];
		assertEquals(Mouse.getScrollEvent(context, true), wheel);
		assertTrue("滚轮事件不能带 MOVE（否则会把光标拉到 0,0）", (wheel & Mouse.PTRFLAGS_MOVE) == 0);

		Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
		assertEquals("排队的位置只补发一次", 3, events.size());
	}

	/**
	 * 物理滚轮方向（默认设置：反转滚动方向 = 开）。
	 * AXIS_VSCROLL +1 = 滚轮向上，RDP 线上必须是 WHEEL|+120（不带 WHEEL_NEGATIVE）；
	 * 向下必须是 WHEEL|NEGATIVE|(256-120)。AXIS_HSCROLL +1 = 向右，HWHEEL 正数 = 向右。
	 */
	@Test public void physicalWheelDirectionMatchesRdpWireSemantics()
	{
		final int rdpUp = Mouse.PTRFLAGS_WHEEL | Mouse.WHEEL_DELTA; // 0x0278
		final int rdpDown =
		    Mouse.PTRFLAGS_WHEEL | Mouse.PTRFLAGS_WHEEL_NEGATIVE | (0x100 - Mouse.WHEEL_DELTA);
		final int rdpRight = Mouse.PTRFLAGS_HWHEEL | Mouse.WHEEL_DELTA; // 0x0478
		final int rdpLeft =
		    Mouse.PTRFLAGS_HWHEEL | Mouse.PTRFLAGS_WHEEL_NEGATIVE | (0x100 - Mouse.WHEEL_DELTA);

		MotionEvent ev = scrollEvent(1f, 0f);
		assertTrue(manager.onGenericMotionEvent(ev));
		ev.recycle();
		assertEquals(1, events.size());
		assertEquals("滚轮向上应下发 RDP 正值（向上）", rdpUp, events.get(0)[2]);

		events.clear();
		ev = scrollEvent(-1f, 0f);
		assertTrue(manager.onGenericMotionEvent(ev));
		ev.recycle();
		assertEquals("滚轮向下应下发 RDP 负值（向下）", rdpDown, events.get(0)[2]);

		events.clear();
		ev = scrollEvent(0f, 1f);
		assertTrue(manager.onGenericMotionEvent(ev));
		ev.recycle();
		assertEquals("横向滚轮向右应下发 RDP 正值（向右）", rdpRight, events.get(0)[2]);

		events.clear();
		ev = scrollEvent(0f, -1f);
		assertTrue(manager.onGenericMotionEvent(ev));
		ev.recycle();
		assertEquals("横向滚轮向左应下发 RDP 负值（向左）", rdpLeft, events.get(0)[2]);
	}

	// ---------------- 鼠标操作不会自动滚动画面 ----------------

	/**
	 * 回归：物理鼠标推到远端画面的下边/右边，或者普通移动、点击、滚轮，
	 * 都不能让外层 ScrollView2D 自己滚动——否则整幅远端桌面会被推走、露出黑边。
	 * 画面位置只应由用户手势或输入法弹出定位逻辑改变。
	 */
	@Test public void mouseAtBottomRightNeverAutoScrollsContainer()
	{
		manager.onSessionViewMouseMove(REMOTE_W - 1, REMOTE_H - 1);
		manager.onSessionViewMouseMove(REMOTE_W + 500, REMOTE_H + 500);
		manager.onSessionViewLeftTouch(REMOTE_W - 1, REMOTE_H - 1, true);
		manager.onSessionViewLeftTouch(REMOTE_W - 1, REMOTE_H - 1, false);
		manager.onSessionViewScroll(true);
		manager.onSessionViewRightTouch(REMOTE_W - 1, REMOTE_H - 1, true);
		Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));

		verify(scrollView, never()).scrollBy(anyInt(), anyInt());
		verify(scrollView, never()).scrollTo(anyInt(), anyInt());
	}

	/**
	 * 输入法弹出时要把“刚点中的输入位置”滚进可视区：按钮按下事件下发时把夹紧后的
	 * 远端坐标记给画面层；移动、抬起、滚轮都不能改写这个落点。
	 */
	@Test public void buttonDownRecordsClickPositionForKeyboardReveal()
	{
		manager.onSessionViewMouseMove(10, 10);
		manager.onSessionViewScroll(true);
		verify(sessionView, never()).setLastClickRemotePosition(anyFloat(), anyFloat());

		manager.onSessionViewLeftTouch(120, 80, true);
		verify(sessionView, times(1)).setLastClickRemotePosition(120f, 80f);

		manager.onSessionViewLeftTouch(120, 80, false);
		verify(sessionView, times(1)).setLastClickRemotePosition(anyFloat(), anyFloat());

		// 超出远端画面的坐标先夹紧再记录（右 500,上 -5 → 199,0）
		manager.onSessionViewRightTouch(500, -5, true);
		verify(sessionView, times(1)).setLastClickRemotePosition(199f, 0f);
	}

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
}
