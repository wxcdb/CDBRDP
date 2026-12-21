package com.freerdp.freerdpcore.presentation;

import java.util.Locale;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * 鼠标 / 触控探针：不连远端，只把 SessionView + TouchPointerView 真实收到的事件链路显示在屏幕上。
 *
 * <p>用同一份生产代码验证三种输入"共存"：
 * <ul>
 *   <li>触控模式（覆盖层隐藏）：手指直接点画面 → SessionView 的触摸手势</li>
 *   <li>触控板模式（覆盖层可见）：手指在覆盖层上滑动/轻点/双指 → TouchPointerView 当触控板</li>
 *   <li>物理鼠标（任何模式下都应可用）：hover/按键/滚轮/拖拽应穿透覆盖层落到 SessionView</li>
 * </ul>
 *
 * 默认按触控板模式（覆盖层可见）启动；加 --ez touchpad false 切到触控模式（覆盖层隐藏）：
 *   adb shell am start -n com.freerdp.afreerdp/com.freerdp.freerdpcore.presentation.MouseProbeActivity
 *   adb shell am start -n com.freerdp.afreerdp/com.freerdp.freerdpcore.presentation.MouseProbeActivity --ez touchpad false
 */
public class MouseProbeActivity extends Activity
    implements SessionView.SessionViewListener, TouchPointerView.TouchPointerListener
{
	private static final String LOG_TAG = "MouseProbe";
	private static final int MAX_LINES = 16;
	private static final long MOVE_LOG_INTERVAL_MS = 120;

	private final StringBuilder lines = new StringBuilder();
	private TextView overlay;
	private SessionView sessionView;
	private TouchPointerView touchPointer;
	// 边缘自动滚动探针：真实 SessionInputManager + ScrollView2D，画面比可视区大
	private SessionInputManager panInputManager;
	private ScrollView2D panScrollView;
	private long lastRawMoveLogMs;
	private long lastMouseMoveLogMs;
	private long lastPointerMoveLogMs;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);

		final boolean touchpadMode = getIntent() == null ||
		                             getIntent().getBooleanExtra("touchpad", true);
		final boolean panProbe = getIntent() != null && getIntent().getBooleanExtra("panprobe", false);

		android.widget.LinearLayout root = new android.widget.LinearLayout(this);
		root.setOrientation(android.widget.LinearLayout.VERTICAL);
		root.setBackgroundColor(Color.BLACK);

		android.widget.FrameLayout stage = new android.widget.FrameLayout(this);

		// 生产用的 SessionView（尺寸来自远端画面；探针里铺满 stage）
		sessionView = new SessionView(this)
		{
			@Override public void onMeasure(int widthSpec, int heightSpec)
			{
				if (getIntent() != null && getIntent().getBooleanExtra("panprobe", false))
				{
					setMeasuredDimension(1800, 1400);
					return;
				}
				setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
			}
		};
		sessionView.setSessionViewListener(this);
		if (panProbe)
		{
			// 画面按 1800x1400 的远端尺寸铺设，放进真实 ScrollView2D：可视区放不下，会滚动
			panScrollView = new ScrollView2D(this)
			{
				@Override protected void onScrollChanged(int l, int t, int oldl, int oldt)
				{
					super.onScrollChanged(l, t, oldl, oldt);
					append(String.format(Locale.US, "SCROLL x=%d y=%d", l, t));
				}
			};
			android.widget.FrameLayout rail = new android.widget.FrameLayout(this);
			rail.addView(sessionView,
			             new android.widget.FrameLayout.LayoutParams(1800, 1400));
			panScrollView.addView(rail,
			                      new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
			                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
			stage.addView(panScrollView,
			              new android.widget.FrameLayout.LayoutParams(
			                  ViewGroup.LayoutParams.MATCH_PARENT,
			                  ViewGroup.LayoutParams.MATCH_PARENT));

			panInputManager = new SessionInputManager(this, panScrollView, sessionView, null,
			                                          new ExtendedKeyboardView(this));
			sessionView.setSessionViewListener(panInputManager);
			final android.graphics.Bitmap fakeSurface =
			    android.graphics.Bitmap.createBitmap(1800, 1400,
			                                         android.graphics.Bitmap.Config.ARGB_8888);
			// 画点网格，确认“画面 + 捕获光标”同时可见（模拟真实会话的 remote surface）
			fakeSurface.eraseColor(0xFF203040);
			final android.graphics.Canvas fc = new android.graphics.Canvas(fakeSurface);
			final android.graphics.Paint fp = new android.graphics.Paint();
			fp.setColor(0xFF88AACC);
			for (int x = 0; x < 1800; x += 150)
				fc.drawLine(x, 0, x, 1400, fp);
			for (int y = 0; y < 1400; y += 150)
				fc.drawLine(0, y, 1800, y, fp);
			try
			{
				java.lang.reflect.Field sf = SessionView.class.getDeclaredField("surface");
				sf.setAccessible(true);
				android.graphics.drawable.BitmapDrawable bd =
				    new android.graphics.drawable.BitmapDrawable(getResources(), fakeSurface);
				bd.setBounds(0, 0, 1800, 1400);
				sf.set(sessionView, bd);
				java.lang.reflect.Field wf = SessionView.class.getDeclaredField("width");
				wf.setAccessible(true);
				wf.setInt(sessionView, 1800);
				java.lang.reflect.Field hf = SessionView.class.getDeclaredField("height");
				hf.setAccessible(true);
				hf.setInt(sessionView, 1400);
				sessionView.requestLayout();
				int[] cursorPx = new int[16 * 16];
				java.util.Arrays.fill(cursorPx, 0xFFFF2020);
				sessionView.setRemoteCursor(cursorPx, 16, 16, 8, 8);
			}
			catch (Exception ex)
			{
				append("fake surface 设置失败: " + ex);
			}
			panInputManager.attachSession(0, fakeSurface);
		}
		else
		{
			stage.addView(sessionView,
			              new android.widget.FrameLayout.LayoutParams(
			                  ViewGroup.LayoutParams.MATCH_PARENT,
			                  ViewGroup.LayoutParams.MATCH_PARENT));
		}

		// 生产用的触控板指针覆盖层（真实 TouchPointerView，不做任何改写）：
		// 可见 = 触控板模式；手指触摸走它的手势，鼠标事件应穿透到下面的 SessionView。
		touchPointer = new TouchPointerView(this);
		touchPointer.setTouchPointerListener(panInputManager != null ? panInputManager : this);
		touchPointer.setVisibility(touchpadMode ? View.VISIBLE : View.INVISIBLE);
		stage.addView(touchPointer,
		              new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
		                                                           ViewGroup.LayoutParams.MATCH_PARENT));

		root.addView(stage, new android.widget.LinearLayout.LayoutParams(
		                          ViewGroup.LayoutParams.MATCH_PARENT, 0, 55f));

		overlay = new TextView(this);
		overlay.setTextColor(Color.WHITE);
		overlay.setBackgroundColor(0xCC000000);
		overlay.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
		overlay.setPadding(24, 24, 24, 24);
		overlay.setClickable(true);
		overlay.setFocusable(false);
		root.addView(overlay, new android.widget.LinearLayout.LayoutParams(
		                           ViewGroup.LayoutParams.MATCH_PARENT, 0, 45f));

		setContentView(root);
		append("探针就绪");
		append("模式：" + (touchpadMode ? "触控板（覆盖层可见）" : "触控（覆盖层隐藏）") +
		       "；物理鼠标应与手指同时可用");
	}

	// 原始事件在最外层先记一笔，验证事件有没有到 Activity
	@Override public boolean dispatchTouchEvent(MotionEvent e)
	{
		logRaw("TOUCH", e);
		return super.dispatchTouchEvent(e);
	}

	@Override public boolean dispatchGenericMotionEvent(MotionEvent e)
	{
		logRaw("GENERIC", e);
		return super.dispatchGenericMotionEvent(e);
	}

	private void logRaw(String channel, MotionEvent e)
	{
		final int action = e.getActionMasked();
		final boolean isMove = action == MotionEvent.ACTION_HOVER_MOVE ||
		                       action == MotionEvent.ACTION_MOVE ||
		                       action == MotionEvent.ACTION_HOVER_ENTER;
		if (isMove)
		{
			final long now = System.currentTimeMillis();
			if (now - lastRawMoveLogMs < MOVE_LOG_INTERVAL_MS)
				return;
			lastRawMoveLogMs = now;
		}
		append(String.format(Locale.US, "%s %s src=0x%x mouse=%b btn=0x%x (%.0f,%.0f)", channel,
		                     actionName(action), e.getSource(),
		                     e.isFromSource(android.view.InputDevice.SOURCE_MOUSE),
		                     e.getButtonState(), e.getX(), e.getY()));
	}

	private static String actionName(int action)
	{
		switch (action)
		{
			case MotionEvent.ACTION_DOWN:
				return "DOWN";
			case MotionEvent.ACTION_UP:
				return "UP";
			case MotionEvent.ACTION_MOVE:
				return "MOVE";
			case MotionEvent.ACTION_CANCEL:
				return "CANCEL";
			case MotionEvent.ACTION_POINTER_DOWN:
				return "PTR_DOWN";
			case MotionEvent.ACTION_POINTER_UP:
				return "PTR_UP";
			case MotionEvent.ACTION_HOVER_ENTER:
				return "HOVER_ENTER";
			case MotionEvent.ACTION_HOVER_MOVE:
				return "HOVER_MOVE";
			case MotionEvent.ACTION_HOVER_EXIT:
				return "HOVER_EXIT";
			case MotionEvent.ACTION_SCROLL:
				return "SCROLL";
			case MotionEvent.ACTION_BUTTON_PRESS:
				return "BTN_PRESS";
			case MotionEvent.ACTION_BUTTON_RELEASE:
				return "BTN_RELEASE";
			default:
				return "ACTION_" + action;
		}
	}

	private void append(String line)
	{
		android.util.Log.i(LOG_TAG, line);
		lines.insert(0, line + "\n");
		int count = 0;
		for (int i = 0; i < lines.length(); i++)
		{
			if (lines.charAt(i) == '\n')
				count++;
		}
		while (count > MAX_LINES)
		{
			int cut = lines.lastIndexOf("\n", lines.length() - 2);
			if (cut < 0)
				break;
			lines.setLength(cut + 1);
			count--;
		}
		if (overlay != null)
			overlay.setText(lines.toString());
	}

	// ==================== SessionView.SessionViewListener（触控模式 / 物理鼠标） ====================

	@Override public void onSessionViewMouseActivity()
	{
		// 物理鼠标在动：生产里这里会恢复系统鼠标光标、收起触控板自带光标
	}

	@Override public void onSessionViewPointerCapture(boolean captured)
	{
		append("指针捕获: " + (captured ? "开（相对鼠标）" : "关（回到绝对定位）"));
	}

	@Override public void onSessionViewBeginTouch()
	{
		append("→ BeginTouch（外层滚动关闭）");
	}

	@Override public void onSessionViewEndTouch()
	{
		append("→ EndTouch（外层滚动恢复）");
	}

	@Override public void onSessionViewLeftTouch(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "→ 左键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onSessionViewMiddleTouch(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "→ 中键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onSessionViewRightTouch(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "→ 右键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onSessionViewMove(int x, int y)
	{
		// 触摸模式的光标移动，日志里不刷屏
	}

	@Override public void onSessionViewMouseMove(int x, int y)
	{
		final long now = System.currentTimeMillis();
		if (now - lastMouseMoveLogMs < MOVE_LOG_INTERVAL_MS)
			return;
		lastMouseMoveLogMs = now;
		append(String.format(Locale.US, "→ 鼠标移动 @%d,%d", x, y));
	}

	@Override public void onSessionViewScroll(boolean down)
	{
		// 默认设置（反转滚动方向 = 开）下 true = 滚轮向上
		append("→ 滚轮 " + (down ? "上" : "下"));
	}

	@Override public void onSessionViewHScroll(boolean right)
	{
		append("→ 横向滚轮 " + (right ? "右" : "左"));
	}

	@Override public void onSessionViewToggleKeyboard()
	{
		append("→ 切换键盘");
	}

	@Override public boolean onSessionViewTapDismissKeyboard()
	{
		return false;
	}

	// ==================== TouchPointerView.TouchPointerListener（触控板模式） ====================

	@Override public void onTouchPointerClose()
	{
		append("触控板: 关闭");
	}

	@Override public void onTouchPointerLeftClick(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "触控板: 左键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onTouchPointerRightClick(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "触控板: 右键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onTouchPointerMiddleClick(int x, int y, boolean down)
	{
		append(String.format(Locale.US, "触控板: 中键 %s @%d,%d", down ? "按下" : "抬起", x, y));
	}

	@Override public void onTouchPointerMove(int x, int y)
	{
		final long now = System.currentTimeMillis();
		if (now - lastPointerMoveLogMs < MOVE_LOG_INTERVAL_MS)
			return;
		lastPointerMoveLogMs = now;
		append(String.format(Locale.US, "触控板: 光标移动 @%d,%d", x, y));
	}

	@Override public void onTouchPointerMoveEnd()
	{
	}

	@Override public void onTouchPointerScroll(int amount)
	{
		append("触控板: 滚轮 amount=" + amount);
	}

	@Override public void onTouchPointerHScroll(int amount)
	{
		append("触控板: 横向滚轮 amount=" + amount);
	}

	@Override public void onTouchPointerToggleKeyboard()
	{
		append("触控板: 切换键盘");
	}

	@Override public void onTouchPointerResetScrollZoom()
	{
	}

	@Override public void onTouchPointerFingerActive()
	{
		// 手指开始操作触控板：生产里这里会隐藏系统鼠标光标（屏幕只留触控板自带光标）
	}

	@Override public boolean onTouchPointerTapDismissKeyboard()
	{
		return false;
	}
}
