package com.freerdp.freerdpcore.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;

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
 * 触控板模式（TouchPointerView）回归测试：
 *  - 单指轻点在光标热点位置发左键
 *  - 长按后轻微滑动（< 拖动阈值）抬手仍是右键，不会变成左键拖拽（Excel 选区突跳回归）
 *  - 长按后明显拖动超过阈值才是左键拖拽，取消手势要补发左键抬起
 *  - 双指轻点右键
 *  - 远端光标热点偏移（Excel 十字光标热点在正中）在移动时保持不变
 *  - 相同光标形状重复下发不触发重新布局
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TouchPointerViewTest implements TouchPointerView.TouchPointerListener
{
	private TouchPointerView view;
	private final List<String> calls = new ArrayList<>();

	@Before public void setUp()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .remove(context.getString(R.string.preference_key_ui_mouse_sensitivity))
		    .remove(context.getString(R.string.preference_key_ui_long_press_ms))
		    .remove(context.getString(R.string.preference_key_ui_drag_start_dp))
		    .commit();
		view = new TouchPointerView(context);
		view.setTouchPointerListener(this);
		view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
		             View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY));
		view.layout(0, 0, 1000, 2000);
		calls.clear(); // 布局完成时会把光标放到屏幕中心并通知一次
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
			view.dispatchTouchEvent(ev);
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

	private float[] hotspot()
	{
		return view.getPointerPosition();
	}

	// ---------------- 用例 ----------------

	@Test public void tapLeftClicksAtCursorHotspotNotFingerPosition()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		send(MotionEvent.ACTION_UP, t, t + 30, 300, 400);

		assertEquals(Arrays.asList("finger", "left:true@500,1000", "left:false@500,1000",
		                           "moveend"),
		             calls);
	}

	@Test public void longPressWithSmallFingerDriftIsRightClickNotDrag()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700); // 超过默认 300ms 长按
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 310, 405); // 约 11px < 16dp
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 312, 407);

		assertEquals("轻微滑动抬手仍是右键", Arrays.asList("finger", "right:true@500,1000",
		                                                 "right:false@500,1000", "moveend"),
		             calls);
	}

	@Test public void longPressThenRealDragHoldsLeftAndReleasesOnUp()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700);
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 340, 400); // +40px > 16dp
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis() + 16, 360, 400);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 32, 360, 400);

		assertEquals(Arrays.asList("finger", "left:true@500,1000", "move@548,1000",
		                           "move@572,1000", "left:false@572,1000", "moveend"),
		             calls);
	}

	@Test public void customLongPressTimeoutSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_long_press_ms), 200)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(220);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 300, 400);
		assertTrue("200ms 设置下应触发长按右键: " + calls, calls.contains("right:true@500,1000"));
	}

	@Test public void customLongPressTimeoutLongerDelaysLongPress()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_long_press_ms), 800)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(600);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 300, 400);
		assertFalse("800ms 设置下 600ms 不应触发长按: " + calls, calls.contains("right:true@500,1000"));
		assertTrue("应按普通点击处理: " + calls, calls.contains("left:true@500,1000"));
	}

	@Test public void customDragStartSettingTakesEffect()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_drag_start_dp), 8)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700);
		// 位移 12px：默认 16dp 不算拖动，调到 8dp 后应进入拖动
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 312, 400);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 312, 400);
		assertTrue("8dp 设置下应开始拖动: " + calls, calls.contains("left:true@500,1000"));
		assertTrue("抬手应释放左键: " + calls,
		           calls.stream().anyMatch(s -> s.startsWith("left:false@")));
	}

	@Test public void customDragStartLongerKeepsRightClick()
	{
		Context context = RuntimeEnvironment.getApplication();
		ApplicationSettingsActivity.get(context)
		    .edit()
		    .putInt(context.getString(R.string.preference_key_ui_drag_start_dp), 64)
		    .commit();
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700);
		// 位移 40px：默认 16dp 会拖动，调到 64dp 后仍应是长按右键
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 340, 400);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 340, 400);
		assertFalse("64dp 设置下 40px 不应拖动: " + calls, calls.contains("left:true@500,1000"));
		assertTrue("应作为长按右键抬起: " + calls, calls.contains("right:true@500,1000"));
	}

	@Test public void cancelDuringLongPressDragReleasesLeftButton()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700);
		send(MotionEvent.ACTION_MOVE, t, SystemClock.uptimeMillis(), 340, 400);
		send(MotionEvent.ACTION_CANCEL, t, SystemClock.uptimeMillis() + 10, 340, 400);

		assertTrue(calls.contains("left:true@500,1000"));
		assertEquals("取消手势必须补发左键抬起", "left:false@548,1000", calls.get(calls.size() - 2));
	}

	@Test public void twoFingerTapRightClicksAtHotspot()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 200, 300);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 30, 200, 300, 400, 500);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), t, t + 80, 200, 300, 400, 500);
		send(MotionEvent.ACTION_UP, t, t + 120, 400, 500);

		assertEquals(Arrays.asList("finger", "right:true@500,1000", "right:false@500,1000",
		                           "moveend"),
		             calls);
	}

	@Test public void remoteCursorHotspotOffsetIsKeptWhileMoving()
	{
		// Excel 的单元格十字光标：32x32，热点在正中 (16,16)
		int[] pixels = new int[32 * 32];
		Arrays.fill(pixels, 0xFFFFFFFF);
		view.setRemoteCursor(pixels, 32, 32, 16, 16);

		final float density = view.getResources().getDisplayMetrics().density;
		final float scale = Math.min(1.5f, (20f * density) / 32f);
		final ImageView cursor = view.findViewById(R.id.tp_cursor);
		assertNotNull(cursor);

		// 初始热点在中心 (500,1000)：图片左上角 = 热点 - 热点偏移
		assertEquals(500f - 16f * scale, cursor.getX(), 0.01f);
		assertEquals(1000f - 16f * scale, cursor.getY(), 0.01f);

		// 单指滑动 60px：按默认 120% 灵敏度热点跟到 572，偏移必须一直保留（旧实现这里会跳回 top-left 对齐）
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 200, 300);
		send(MotionEvent.ACTION_MOVE, t, t + 16, 230, 300);
		send(MotionEvent.ACTION_MOVE, t, t + 32, 260, 300);
		send(MotionEvent.ACTION_UP, t, t + 48, 260, 300);

		final float expectedX =
		    500f + 60f * ApplicationSettingsActivity.getMouseSensitivityScale(
		               RuntimeEnvironment.getApplication());
		final float[] hp = hotspot();
		assertEquals(expectedX, hp[0], 0.01f);
		assertEquals(1000f, hp[1], 0.01f);
		assertEquals(expectedX - 16f * scale, cursor.getX(), 0.01f);
		assertEquals(1000f - 16f * scale, cursor.getY(), 0.01f);
	}

	@Test public void repeatedIdenticalRemoteCursorDoesNotRelayout()
	{
		int[] pixels = new int[16 * 16];
		Arrays.fill(pixels, 0xFF00FF00);
		view.setRemoteCursor(pixels, 16, 16, 0, 0);
		ImageView cursor = view.findViewById(R.id.tp_cursor);
		ViewGroupLayoutParamsHolder holder = new ViewGroupLayoutParamsHolder(cursor);
		view.setRemoteCursor(pixels.clone(), 16, 16, 0, 0);
		assertTrue("相同内容的光标不应重建 LayoutParams",
		           holder.params == cursor.getLayoutParams());
	}

	private static class ViewGroupLayoutParamsHolder
	{
		final android.view.ViewGroup.LayoutParams params;

		ViewGroupLayoutParamsHolder(ImageView v)
		{
			params = v.getLayoutParams();
		}
	}

	@Test public void defaultCursorHotspotOffsetMatchesArrowTip()
	{
		final ImageView cursor = view.findViewById(R.id.tp_cursor);
		final int size = view.getResources().getDimensionPixelSize(R.dimen.tp_cursor_size);
		assertEquals(500f - 6f / 24f * size, cursor.getX(), 0.01f);
		assertEquals(1000f - 2f / 24f * size, cursor.getY(), 0.01f);
		assertFalse(cursor.getVisibility() != View.VISIBLE);
	}

	@Test public void twoSequentialSingleFingerDragsBothMoveCursor()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 200, 300);
		send(MotionEvent.ACTION_MOVE, t0, t0 + 16, 240, 300);
		send(MotionEvent.ACTION_UP, t0, t0 + 32, 240, 300);
		assertEquals(548f, hotspot()[0], 0.01f); // +40px * 默认 120%

		final long t1 = SystemClock.uptimeMillis() + 50;
		send(MotionEvent.ACTION_DOWN, t1, t1, 200, 500);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 16, 240, 500);
		send(MotionEvent.ACTION_UP, t1, t1 + 32, 240, 500);
		assertEquals("第二次拖动光标仍要移动", 596f, hotspot()[0], 0.01f);
	}

	@Test public void twoSequentialLongPressDragsBothHoldLeftAndRelease()
	{
		final long t0 = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t0, t0, 300, 400);
		idleMain(700);
		send(MotionEvent.ACTION_MOVE, t0, SystemClock.uptimeMillis(), 340, 400);
		send(MotionEvent.ACTION_MOVE, t0, SystemClock.uptimeMillis() + 16, 360, 400);
		send(MotionEvent.ACTION_UP, t0, SystemClock.uptimeMillis() + 32, 360, 400);

		final long t1 = SystemClock.uptimeMillis() + 50;
		send(MotionEvent.ACTION_DOWN, t1, t1, 300, 400);
		idleMain(700);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis(), 340, 400);
		send(MotionEvent.ACTION_MOVE, t1, SystemClock.uptimeMillis() + 16, 360, 400);
		send(MotionEvent.ACTION_UP, t1, SystemClock.uptimeMillis() + 32, 360, 400);

		long downs = calls.stream().filter(s -> s.startsWith("left:true@")).count();
		long ups = calls.stream().filter(s -> s.startsWith("left:false@")).count();
		assertEquals("两次长按拖拽都要按下左键: " + calls, 2, downs);
		assertEquals("两次长按拖拽都要松开左键: " + calls, 2, ups);
	}

	@Test public void doubleTapSendsTwoLeftClicks()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		send(MotionEvent.ACTION_UP, t, t + 20, 300, 400);
		send(MotionEvent.ACTION_DOWN, t + 100, t + 100, 302, 402);
		send(MotionEvent.ACTION_UP, t + 100, t + 120, 302, 402);

		long downs = calls.stream().filter(s -> s.startsWith("left:true@")).count();
		long ups = calls.stream().filter(s -> s.startsWith("left:false@")).count();
		assertEquals("双击必须是两次完整左键点击: " + calls, 2, downs);
		assertEquals("双击必须是两次完整左键点击: " + calls, 2, ups);
	}

	@Test public void dragAfterRightClickStillMovesCursor()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 300, 400);
		idleMain(700);
		send(MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis() + 10, 300, 400);
		assertTrue(calls.contains("right:true@500,1000"));

		final long t1 = SystemClock.uptimeMillis() + 50;
		send(MotionEvent.ACTION_DOWN, t1, t1, 200, 300);
		send(MotionEvent.ACTION_MOVE, t1, t1 + 16, 240, 300);
		send(MotionEvent.ACTION_UP, t1, t1 + 32, 240, 300);
		assertEquals("右键之后的滑动仍要移动光标", 548f, hotspot()[0], 0.01f);
	}

	@Test public void threeFingerTapTogglesKeyboard()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 10, 100, 100, 200, 100);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2), t, t + 20, 100, 100, 200, 100, 300,
		     100);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 2), t, t + 40, 100, 100, 200, 100, 300,
		     100);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 1), t, t + 50, 100, 100, 200, 100);
		send(MotionEvent.ACTION_UP, t, t + 60, 100, 100);
		assertTrue("三指轻点应切换键盘: " + calls, calls.contains("toggleKeyboard"));
	}

	@Test public void twoFingerScrollEmitsWheelNotches()
	{
		final long t = SystemClock.uptimeMillis();
		send(MotionEvent.ACTION_DOWN, t, t, 100, 500);
		send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), t, t + 10, 100, 500, 300, 500);
		send(MotionEvent.ACTION_MOVE, t, t + 26, 100, 460, 300, 460);
		send(MotionEvent.ACTION_MOVE, t, t + 42, 100, 420, 300, 420);
		send(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), t, t + 60, 100, 420, 300, 420);
		send(MotionEvent.ACTION_UP, t, t + 80, 300, 420);
		assertTrue("双指滑动应发滚轮刻度: " + calls,
		           calls.stream().anyMatch(s -> s.startsWith("scroll:")));
		assertFalse("双指滑动不能右键", calls.stream().anyMatch(s -> s.startsWith("right:")));
	}

	// ---------------- Listener ----------------

	@Override public void onTouchPointerClose()
	{
		calls.add("close");
	}

	@Override public void onTouchPointerLeftClick(int x, int y, boolean down)
	{
		calls.add("left:" + down + "@" + x + "," + y);
	}

	@Override public void onTouchPointerRightClick(int x, int y, boolean down)
	{
		calls.add("right:" + down + "@" + x + "," + y);
	}

	@Override public void onTouchPointerMiddleClick(int x, int y, boolean down)
	{
		calls.add("middle:" + down + "@" + x + "," + y);
	}

	@Override public void onTouchPointerMove(int x, int y)
	{
		calls.add("move@" + x + "," + y);
	}

	@Override public void onTouchPointerMoveEnd()
	{
		calls.add("moveend");
	}

	@Override public void onTouchPointerScroll(int amount)
	{
		calls.add("scroll:" + amount);
	}

	@Override public void onTouchPointerHScroll(int amount)
	{
		calls.add("hscroll:" + amount);
	}

	@Override public void onTouchPointerToggleKeyboard()
	{
		calls.add("toggleKeyboard");
	}

	@Override public void onTouchPointerResetScrollZoom()
	{
	}

	@Override public void onTouchPointerFingerActive()
	{
		calls.add("finger");
	}

	@Override public boolean onTouchPointerTapDismissKeyboard()
	{
		return false;
	}
}