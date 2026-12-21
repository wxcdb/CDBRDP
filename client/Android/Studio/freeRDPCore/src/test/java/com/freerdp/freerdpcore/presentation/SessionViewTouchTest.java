package com.freerdp.freerdpcore.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import com.freerdp.freerdpcore.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 触摸模式（SessionView 上的手指手势）回归测试：
 *  - 轻点只发一次左键单击，按下瞬间不先把光标甩过去
 *  - 长按后手指轻微滑动（< 拖动阈值）抬手仍是右键（Excel 单元格突跳的回归）
 *  - 长按后明显拖动超过阈值才是左键拖拽，抬手松开左键
 *  - 长按拖拽中途第二指落下 / 取消手势：补发左键抬起，不卡键
 *  - 双指轻点两指先后抬起间隔 > 180ms 仍识别为右键
 *  - 双击的第二次点击落在第二次按下的位置
 *  - 慢速单指拖动越过 touchSlop 立刻移动光标（无 24dp 死区、不误判为滚动）
 *  - 快速单指滑动仍然触发滚轮
 *  - 三指轻点切换键盘，且 Begin/EndTouch 成对出现
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SessionViewTouchTest implements SessionView.SessionViewListener
{
	private SessionView view;
	private final List<String> calls = new ArrayList<>();

	@Before public void setUp()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .remove(context.getString(R.string.preference_key_ui_touch_double_tap_ms))
		    .remove(context.getString(R.string.preference_key_ui_touch_double_tap_slop_dp))
		    .remove(context.getString(R.string.preference_key_ui_long_press_ms))
		    .remove(context.getString(R.string.preference_key_ui_drag_start_dp))
		    .remove(context.getString(R.string.preference_key_ui_mouse_sensitivity))
		    .commit();
		view = new SessionView(context);
		view.setSessionViewListener(this);
		calls.clear();
	}

	// ---------------- 事件构造 ----------------

	private static MotionEvent finger(int action, long downTime, long eventTime, float... xy)
	{
		final int n = xy.length / 2;
		MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
		MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
		for (int i = 0; i < n; i++)
		{
			props[i] = new MotionEvent.PointerProperties();
			props[i].id = i;
			props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
			coords[i] = new MotionEvent.PointerCoords();
			coords[i].x = xy[2 * i];
			coords[i].y = xy[2 * i + 1];
			coords[i].pressure = 1f;
			coords[i].size = 1f;
		}
		return MotionEvent.obtain(downTime, eventTime, action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
		                          InputDevice.SOURCE_TOUCHSCREEN, 0);
	}

	private static int pointerAction(int maskedAction, int pointerIndex)
	{
		return maskedAction | (pointerIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
	}

	private void send(int action, long downTime, long eventTime, float... xy)
	{
		MotionEvent ev = finger(action, downTime, eventTime, xy);
		try
		{
			view.onTouchEvent(ev);
		}
		finally
		{
			ev.recycle();
		}
	}

	private void idleMain(long ms)
	{
		Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
	}

	// ---------------- 用例 ----------------

	@Test public void newDefaultsMatchTestedValues()
	{
		Context context = RuntimeEnvironment.getApplication();
		assertEquals(120, ApplicationSettingsActivity.getMouseSensitivity(context));
		assertEquals(350, ApplicationSettingsActivity.getTouchDoubleTapTimeoutMs(context));
		assertEquals(36, ApplicationSettingsActivity.getTouchDoubleTapSlopDp(context));
		assertEquals(300, ApplicationSettingsActivity.getLongPressTimeoutMs(context));
		assertEquals(16, ApplicationSettingsActivity.getDragStartDp(context));
	}

	@Test public void tapSendsSingleLeftClickAtTapPointAndNoEarlyMove()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		assertEquals("按下瞬间不应先发光标移动",Arrays.asList("begin"), calls);
		send(MotionEvent.ACTION_UP, t, t + 20, 120, 80);

		assertEquals(Arrays.asList("begin", "left:true@120,80", "left:false@120,80", "end"), calls);
	}

	@Test public void longPressWithSmallFingerDriftLiftsAsRightClick()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(800); // 触发长按（默认 300ms）
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 130, 88); // 约 12.8px < 16dp
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 20, 130, 88);

		assertEquals("轻微滑动不能被误判成左键拖拽", Arrays.asList("begin", "right:true@120,80",
		                                                         "right:false@120,80", "end"),
		             calls);
	}

	@Test public void longPressThenRealDragSelectsWithLeftButton()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 170, 80); // +50px > 16dp
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis() + 16, 220, 80);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 32, 220, 80);

		assertEquals(Arrays.asList("begin", "left:true@120,80", "abs@170,80", "abs@220,80",
		                           "left:false@220,80", "end"),
		             calls);
	}

	@Test public void secondFingerDuringLongPressDragReleasesLeftButton()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 170, 80);
		assertTrue(calls.contains("left:true@120,80"));
		assertFalse("拖拽中还没抬起", calls.contains("left:false@170,80"));

		// 第二根手指落下（距第一根 DOWN 已超过 180ms，双指检测会取消单指手势）
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, SystemClock.uptimeMillis() + 10,
		     170, 80, 300, 300);

		assertTrue("第二指落下必须补发左键抬起", calls.contains("left:false@170,80"));
	}

	@Test public void twoFingerTapWithSlowSecondLiftStillOpensContextMenu()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 30, 100, 100, 200, 200);
		// 两指先后抬起间隔 300ms（> 旧的 180ms 阈值）
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), t, t + 300, 100, 100, 200, 200);
		send(MotionEvent.ACTION_UP, t, t + 600, 200, 200);

		assertEquals(Arrays.asList("begin", "right:true@150,150", "right:false@150,150", "end"),
		             calls);
	}

	@Test public void doubleTapSecondClickSnapsToFirstTapPoint()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		// 第二次落点偏移 12,8 像素：必须吸附到第一次点击坐标，否则 Windows 双击位置容差（4px）不认
		send(MotionEvent.ACTION_DOWN, t, t + 100, 112, 108);
		send(MotionEvent.ACTION_UP, t, t + 120, 112, 108);

		assertEquals(Arrays.asList("begin", "left:true@100,100", "left:false@100,100", "end",
		                           "begin", "left:true@100,100", "left:false@100,100", "end"),
		             calls);
	}

	@Test public void doubleTapWithThirtyPixelJitterStillSnapsToFirstPoint()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 120, 130, 100);
		send(MotionEvent.ACTION_UP, t, t + 140, 130, 100);

		long samePoint = calls.stream().filter(s -> s.equals("left:true@100,100")).count();
		assertEquals("两次左键按下必须落在同一坐标: " + calls, 2, samePoint);
		assertFalse("第二次点击不应落在偏移后的坐标: " + calls, calls.contains("left:true@130,100"));
	}

	@Test public void doubleTapSecondPressWobbleBeyondNormalSlopStillClicksSnapped()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		// 第二次按下期间手指挪了 30px（超过普通轻点 16dp 容差，但在双击 36dp 容差内）
		send(MotionEvent.ACTION_DOWN, t, t + 150, 100, 100);
		send(MotionEvent.ACTION_MOVE, t, t + 210, 130, 100);
		send(MotionEvent.ACTION_UP, t, t + 220, 130, 100);

		long samePoint = calls.stream().filter(s -> s.equals("left:true@100,100")).count();
		assertEquals("第二次仍应点击并吸附到第一次落点: " + calls, 2, samePoint);
	}

	@Test public void doubleTapFartherApartThanSlopDoesNotSnap()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 120, 160, 100);
		send(MotionEvent.ACTION_UP, t, t + 140, 160, 100);

		assertTrue(calls.contains("left:true@100,100"));
		assertTrue("距离过远应按两次普通点击处理: " + calls, calls.contains("left:true@160,100"));
	}

	@Test public void tripleTapWithJitterKeepsSnappingToFirstPoint()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 100, 110, 105);
		send(MotionEvent.ACTION_UP, t, t + 120, 110, 105);
		send(MotionEvent.ACTION_DOWN, t, t + 200, 95, 108);
		send(MotionEvent.ACTION_UP, t, t + 220, 95, 108);

		long samePoint = calls.stream().filter(s -> s.equals("left:true@100,100")).count();
		assertEquals("三击三次点击都应在第一次落点: " + calls, 3, samePoint);
	}

	@Test public void doubleTapBeyondTimeoutStartsNewClick()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		// 间隔 600ms，超过双击窗口
		send(MotionEvent.ACTION_DOWN, t, t + 620, 130, 100);
		send(MotionEvent.ACTION_UP, t, t + 640, 130, 100);

		assertTrue(calls.contains("left:true@100,100"));
		assertTrue("超时后按新点击落点下发: " + calls, calls.contains("left:true@130,100"));
	}

	@Test public void defaultDoubleTapTimeoutIs350msInclusive()
	{
		final long t = SystemClock.uptimeMillis();
		// 第二次抬起距第一次抬起恰好 350ms：仍吸附
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 100, 112, 100);
		send(MotionEvent.ACTION_UP, t, t + 370, 112, 100);
		assertEquals("恰好 350ms 应吸附: " + calls, 2,
		             calls.stream().filter(s -> s.equals("left:true@100,100")).count());

		calls.clear();
		final long t2 = t + 1000;
		// 第二次抬起距第一次抬起 351ms：按新点击落点下发
		send(MotionEvent.ACTION_DOWN, t2, t2, 100, 100);
		send(MotionEvent.ACTION_UP, t2, t2 + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t2, t2 + 100, 112, 100);
		send(MotionEvent.ACTION_UP, t2, t2 + 371, 112, 100);
		assertTrue("超过 350ms 不应吸附: " + calls, calls.contains("left:true@112,100"));
	}

	@Test public void customDoubleTapTimeoutSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_touch_double_tap_ms), 450)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		// 间隔 400ms：默认 350ms 不吸附，调大到 450ms 后吸附
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 200, 112, 100);
		send(MotionEvent.ACTION_UP, t, t + 420, 112, 100);
		assertEquals("450ms 设置下应吸附: " + calls, 2,
		             calls.stream().filter(s -> s.equals("left:true@100,100")).count());
	}

	@Test public void doubleTapSlopZeroDisablesSnapping()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_touch_double_tap_slop_dp), 0)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 100, 110, 100);
		send(MotionEvent.ACTION_UP, t, t + 120, 110, 100);
		assertTrue("关闭吸附后按新落点点击: " + calls, calls.contains("left:true@110,100"));
	}

	@Test public void customDoubleTapSlopSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_touch_double_tap_slop_dp), 48)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		// 落点偏移 40px：超过默认 36dp，但在 48dp 设置内
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(MotionEvent.ACTION_UP, t, t + 20, 100, 100);
		send(MotionEvent.ACTION_DOWN, t, t + 100, 140, 100);
		send(MotionEvent.ACTION_UP, t, t + 120, 140, 100);
		assertEquals("48dp 设置下应吸附: " + calls, 2,
		             calls.stream().filter(s -> s.equals("left:true@100,100")).count());
	}

	@Test public void customLongPressTimeoutSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_long_press_ms), 200)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(220);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis(), 120, 80);
		assertTrue("200ms 设置下应触发长按右键: " + calls,
		           calls.contains("right:true@120,80"));
	}

	@Test public void customLongPressTimeoutLongerDelaysLongPress()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_long_press_ms), 800)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(600);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis(), 120, 80);
		assertFalse("800ms 设置下 600ms 不应触发长按右键: " + calls,
		            calls.contains("right:true@120,80"));
		assertTrue("应按普通点击处理: " + calls, calls.contains("left:true@120,80"));
	}

	@Test public void customDragStartSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_drag_start_dp), 8)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(600);
		// 位移 12px：默认 16dp 不算拖动，调到 8dp 后应进入拖动
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 132, 80);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 16, 132, 80);
		assertTrue("8dp 设置下应开始拖动并按住左键: " + calls, calls.contains("left:true@120,80"));
		assertTrue("抬手应释放左键: " + calls, calls.contains("left:false@132,80"));
	}

	@Test public void customDragStartLongerKeepsRightClick()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_drag_start_dp), 64)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(600);
		// 位移 40px：默认 16dp 会拖动，调到 64dp 后仍应是长按右键
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 160, 80);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 16, 160, 80);
		assertFalse("64dp 设置下 40px 不应拖动: " + calls, calls.contains("left:true@120,80"));
		assertTrue("应作为长按右键抬起: " + calls, calls.contains("right:true@120,80"));
	}

	@Test public void slowDragMovesCursorImmediatelyAfterTouchSlop()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		// 越过 touchSlop 即开始移动光标（旧逻辑要等到 24dp 才动，还容易误判成滚动）
		send(MotionEvent.ACTION_MOVE, t, t + 400, 124, 100);
		send(MotionEvent.ACTION_MOVE, t, t + 800, 160, 100);
		send(MotionEvent.ACTION_UP, t, t + 820, 160, 100);

		assertEquals(Arrays.asList("begin", "abs@124,100", "abs@160,100", "end"), calls);
	}

	@Test public void fastSwipeScrollsInsteadOfMovingCursor()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 500);
		send(MotionEvent.ACTION_MOVE, t, t + 16, 400, 500);
		send(MotionEvent.ACTION_UP, t, t + 32, 400, 500);

		assertFalse("快速滑动不应移动光标", calls.stream().anyMatch(s -> s.startsWith("abs@")));
		assertTrue("快速横向滑动应触发横向滚动", calls.stream().anyMatch(s -> s.startsWith("hscroll:")));
		assertTrue(calls.contains("begin"));
		assertTrue(calls.contains("end"));
	}

	@Test public void threeFingerTapTogglesKeyboardAndBalancesBeginEnd()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 20, 100, 100, 200, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2), t, t + 40, 100, 100, 200, 100,
		     300, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 2), t, t + 80, 100, 100, 200, 100, 300,
		     100);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 1), t, t + 100, 100, 100, 200, 100);
		send(MotionEvent.ACTION_UP, t, t + 120, 100, 100);

		assertEquals(Arrays.asList("begin", "toggleKeyboard", "end"), calls);
	}

	@Test public void tapThenImmediateLongPressDragStillSelects()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 100, 100);
		send(MotionEvent.ACTION_UP, t0, t0 + 20, 100, 100);

		// 点一下后 100ms 内在附近再次按下（会被 GestureDetector 视为双击的第二击），
		// 按住不放再拖动必须是长按拖拽，不能被双击状态吞掉。
		final long t1 = t0 + 120;
		send(MotionEvent.ACTION_DOWN, t1, t1, 108, 104);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis(), 160, 104);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis() + 16, 220, 104);
		send(MotionEvent.ACTION_UP, t1, SystemClock.uptimeMillis() + 32, 220, 104);

		// 第二下 DOWN 会先作为双击补发一次点击（left:true/left:false@108,104），
		// 按住不放后应再进入长按拖拽：左键按下 -> 移动 -> 在抬手处松开。
		assertTrue("第二下长按后拖动必须发出光标移动: " + calls,
		           calls.contains("abs@160,104") && calls.contains("abs@220,104"));
		String lastLeft = calls.stream().filter(s -> s.startsWith("left:")).reduce((a, b) -> b).orElse("");
		assertEquals("长按拖拽抬手必须在 220,104 松开左键: " + calls, "left:false@220,104", lastLeft);
	}

	@Test public void tapThenImmediateDragMovesCursor()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 100, 100);
		send(MotionEvent.ACTION_UP, t0, t0 + 20, 100, 100);

		// 点一下后很快再次按下并直接拖动：应退出双击状态，照常移动光标
		final long t1 = t0 + 120;
		send(MotionEvent.ACTION_DOWN, t1, t1 + 10, 108, 104);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 400, 140, 104);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 800, 180, 104);
		send(MotionEvent.ACTION_UP, t1, t1 + 820, 180, 104);

		assertTrue("第二次按下后的拖动必须能移动光标: " + calls,
		           calls.contains("abs@140,104") && calls.contains("abs@180,104"));
	}

	@Test public void twoSequentialLongPressDragsBothSelect()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 120, 80);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t0, SystemClock.uptimeMillis(), 170, 80);
		send(MotionEvent.ACTION_MOVE, t0, SystemClock.uptimeMillis() + 16, 220, 80);
		send(MotionEvent.ACTION_UP, t0, SystemClock.uptimeMillis() + 32, 220, 80);

		final long t1 = SystemClock.uptimeMillis() + 50;
		send(MotionEvent.ACTION_DOWN, t1, t1, 320, 380);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis(), 370, 380);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis() + 16, 420, 380);
		send(MotionEvent.ACTION_UP, t1, SystemClock.uptimeMillis() + 32, 420, 380);

		long downs = calls.stream().filter(s -> s.startsWith("left:true@")).count();
		long ups = calls.stream().filter(s -> s.startsWith("left:false@")).count();
		assertEquals("两次长按拖拽都要按下左键: " + calls, 2, downs);
		assertEquals("两次长按拖拽都要松开左键: " + calls, 2, ups);
	}

	@Test public void twoSequentialSlowDragsBothMoveCursor()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 100, 100);
		send(MotionEvent.ACTION_MOVE, t0, t0 + 400, 124, 100);
		send(MotionEvent.ACTION_MOVE, t0, t0 + 800, 160, 100);
		send(MotionEvent.ACTION_UP, t0, t0 + 820, 160, 100);

		final long t1 = SystemClock.uptimeMillis() + 50;
		send(MotionEvent.ACTION_DOWN, t1, t1, 300, 300);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 400, 324, 300);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 800, 360, 300);
		send(MotionEvent.ACTION_UP, t1, t1 + 820, 360, 300);

		assertEquals(Arrays.asList("begin", "abs@124,100", "abs@160,100", "end",
		                           "begin", "abs@324,300", "abs@360,300", "end"),
		             calls);
	}

	@Test public void tripleTapEmitsThreeLeftClicks()
	{
		final long t = SystemClock.uptimeMillis();
		for (int i = 0; i < 3; i++)
		{
			final long ts = t + i * 100L;
			send(MotionEvent.ACTION_DOWN, ts, ts, 100, 100);
			send(MotionEvent.ACTION_UP, ts, ts + 20, 100, 100);
		}
		long downs = calls.stream().filter(s -> s.equals("left:true@100,100")).count();
		long ups = calls.stream().filter(s -> s.equals("left:false@100,100")).count();
		assertEquals("连点三次应下发三次左键按下: " + calls, 3, downs);
		assertEquals("连点三次应下发三次左键抬起: " + calls, 3, ups);
	}

	@Test public void rightClickWithDriftThenNextTapStillWorks()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 120, 80);
		idleMain(800);
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 130, 88);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 20, 130, 88);
		assertTrue(calls.contains("right:true@120,80"));
		assertTrue(calls.contains("right:false@120,80"));

		final long t1 = SystemClock.uptimeMillis() + 100;
		send(MotionEvent.ACTION_DOWN, t1, t1, 220, 180);
		send(MotionEvent.ACTION_UP, t1, t1 + 20, 220, 180);
		assertTrue("右键之后的轻点仍要能正常点击: " + calls,
		           calls.contains("left:true@220,180") && calls.contains("left:false@220,180"));
	}

	@Test public void twoFingerScrollAnchorsCursorAtFirstFingerWithoutClick()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 500);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 10, 100, 500, 300, 500);
		send(MotionEvent.ACTION_MOVE, t, t + 26, 100, 460, 300, 460);
		send(MotionEvent.ACTION_MOVE, t, t + 42, 100, 420, 300, 420);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), t, t + 60, 100, 420, 300, 420);
		send(MotionEvent.ACTION_UP, t, t + 80, 300, 420);

		assertTrue("双指滑动应触发滚轮: " + calls,
		           calls.stream().anyMatch(s -> s.startsWith("vscroll:")));
		assertTrue("双指滚动前应把光标定位到第一指落点: " + calls, calls.contains("abs@100,500"));
		int anchorIndex = calls.indexOf("abs@100,500");
		int firstScrollIndex = -1;
		for (int i = 0; i < calls.size(); i++)
		{
			if (calls.get(i).startsWith("vscroll:"))
			{
				firstScrollIndex = i;
				break;
			}
		}
		assertTrue("光标定位必须发生在滚轮之前", anchorIndex >= 0 && anchorIndex < firstScrollIndex);
		assertFalse("双指滚动不应触发点击",
		            calls.stream().anyMatch(s -> s.startsWith("left:") || s.startsWith("right:")));
	}

	// ---------------- Listener ----------------

	@Override public void onSessionViewMouseActivity()
	{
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