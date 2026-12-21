/*
   Android Session Input Manager

   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import com.freerdp.freerdpcore.services.LibFreeRDP;
import com.freerdp.freerdpcore.utils.KeyboardMapper;
import com.freerdp.freerdpcore.utils.Mouse;

public class SessionInputManager
    implements SessionView.SessionViewListener, TouchPointerView.TouchPointerListener,
               KeyboardMapper.KeyProcessingListener, ExtendedKeyboardView.Listener
{
	private static final String TAG = "FreeRDP.Input";

	private static final int SCROLLING_TIMEOUT = 16;
	private static final int SCROLLING_DISTANCE = 12;
	private static final int SCROLLING_EDGE_MARGIN = 16;
	// 光标移动节流窗口：8ms（约 125Hz），高刷触屏/高采样率鼠标下仍然跟手；
	// 之前 16ms 在快速拖动时会明显发涩。
	private static final int MOVE_EVENT_THROTTLE_MS = 8;

	private static final int MSG_SEND_MOVE_EVENT = 1;
	private static final int MSG_SCROLLING_REQUESTED = 2;

	private final Context context;
	private final KeyboardMapper keyboardMapper;
	private final ScrollView2D scrollView;
	private final SessionView sessionView;
	private final TouchPointerView touchPointerView;
	private final ExtendedKeyboardView keyboard;
	private final PinchZoomListener pinchZoomListener = new PinchZoomListener();

	// Native FreeRDP instance handle. 0 until attachSession() is called (i.e. before connect).
	private volatile long instance = 0;
	private volatile Bitmap bitmap;
	private int screenWidth;
	private int screenHeight;
	private long lastMoveSentTime = 0;
	// 节流窗口内只保留最新位置：连续拖动时不会因为每条事件都重新排队而把发送无限推迟
	private int pendingMoveX, pendingMoveY;
	// 触控板拖动时每次 MOVE 都要用：坐标复用同一个 Point，别每帧分配
	private final Point reusedPoint = new Point();
	// 自动滚边开关也是每次 MOVE 读一次设置，缓存 500ms，改设置后仍然几乎立即生效
	private boolean autoScrollCached = false;
	private long autoScrollCachedAt = 0;

	// we asked the IME to show; the window has not necessarily animated it in yet
	private boolean softInputRequested = false;
	// the IME reported a non-zero inset, i.e. it really is on screen
	private boolean softInputVisible = false;

	private final Handler handler;

	public SessionInputManager(Context context, ScrollView2D scrollView, SessionView sessionView,
	                           TouchPointerView touchPointerView, ExtendedKeyboardView keyboard)
	{
		this.context = context;
		this.scrollView = scrollView;
		this.sessionView = sessionView;
		this.touchPointerView = touchPointerView;
		this.keyboard = keyboard;
		this.handler = new InputHandler();

		this.keyboardMapper = new KeyboardMapper();
		this.keyboardMapper.init(context);

		keyboard.setListener(this);
	}

	// Binds this manager to a live FreeRDP session. Until called, all input events are dropped.
	public void attachSession(long instance, Bitmap surface)
	{
		this.instance = instance;
		this.bitmap = surface;
		this.lastMoveSentTime = 0;
		cancelDelayedMoveEvent();
		pendingMoveX = 0;
		pendingMoveY = 0;
		keyboardMapper.reset(this);
	}

	// Called when the session bitmap is created or replaced (OnSettingsChanged / OnGraphicsResize).
	public void setBitmap(Bitmap bitmap)
	{
		this.bitmap = bitmap;
	}

	/**
	 * Drops the native session handle and cancels all pending input events.
	 * Called from Activity.onDestroy before the native session is freed, so a delayed
	 * Handler message can never invoke JNI on a freed instance.
	 */
	public void detachSession()
	{
		handler.removeCallbacksAndMessages(null);
		instance = 0;
		bitmap = null;
		lastMoveSentTime = 0;
		pendingMoveX = 0;
		pendingMoveY = 0;
		keyboardMapper.clearlAllModifiers();
	}

	// Returns a listener that can be wired into a ScaleGestureDetector for pinch-to-zoom.
	public ScaleGestureDetector.OnScaleGestureListener getPinchZoomListener()
	{
		return pinchZoomListener;
	}

	// Called once the screen dimensions are known (onGlobalLayout) and on bindSession.
	public void setScreenSize(int width, int height)
	{
		this.screenWidth = width;
		this.screenHeight = height;
	}

	// Shows or hides the key bar together with the system IME.
	public void toggleKeyboard()
	{
		if (keyboard.getVisibility() == View.VISIBLE)
		{
			hideKeyboards();
		}
		else
		{
			keyboard.setExpanded(false, false);
			keyboard.setVisibility(View.VISIBLE);
			setSoftInputState(true);
		}
	}

	// Called from onPause and back-press handling.
	public void hideKeyboards()
	{
		keyboard.setExpanded(false, false);
		keyboard.setVisibility(View.GONE);
		setSoftInputState(false);
		keyboardMapper.clearlAllModifiers();
		// the IME dismiss animation may re-show the nav bar after the refresh above
		scrollView.post(this::refreshSystemBars);
	}

	// Returns true if the back press was consumed by the keyboard.
	public boolean handleKeyboardBack()
	{
		if (keyboard.getVisibility() != View.VISIBLE)
			return false;

		if (keyboard.isExpanded())
		{
			keyboard.setExpanded(false, false);
			// deliberately no IME here, so the next back press hides the bar as well
			refreshSystemBars();
			scrollView.requestApplyInsets();
			return true;
		}

		hideKeyboards();
		return true;
	}

	// True if the system soft keyboard (IME) is up or on its way up.
	public boolean isSoftInputActive()
	{
		return keyboard.getVisibility() == View.VISIBLE && (softInputRequested || softInputVisible);
	}

	// Fed from the window insets listener. The IME only counts as gone once it has been seen on
	// screen: the insets pass right after showSoftInput() still reports a zero inset.
	public void onImeVisibilityChanged(boolean visible)
	{
		if (visible == softInputVisible)
			return;
		softInputVisible = visible;
		if (!visible)
			softInputRequested = false;
		refreshSystemBars();
	}

	private void refreshSystemBars()
	{
		if (context instanceof SessionActivity)
			((SessionActivity)context).hideSystemBars();
	}

	private void setSoftInputState(boolean state)
	{
		softInputRequested = state;
		if (!state)
			softInputVisible = false;
		InputMethodManager mgr =
		    (InputMethodManager)context.getSystemService(Context.INPUT_METHOD_SERVICE);

		if (state)
		{
			sessionView.requestFocus();
			mgr.showSoftInput(sessionView, InputMethodManager.SHOW_IMPLICIT);
		}
		else
		{
			mgr.hideSoftInputFromWindow(sessionView.getWindowToken(), 0);
		}
		refreshSystemBars();
		scrollView.requestApplyInsets();
	}

	// Cancels any pending delayed-move events; called on connection failure / disconnect.
	public void cancelPendingEvents()
	{
		handler.removeMessages(MSG_SEND_MOVE_EVENT);
		handler.removeMessages(MSG_SCROLLING_REQUESTED);
		lastMoveSentTime = 0;
	}

	// Forwards a physical-mouse scroll event (e.g. external mouse wheel) into the session.
	public boolean onGenericMotionEvent(MotionEvent e)
	{
		if (instance == 0)
			return false;
		if (e.getAction() != MotionEvent.ACTION_SCROLL)
			return false;

		final float vScroll = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
		final float hScroll = e.getAxisValue(MotionEvent.AXIS_HSCROLL);
		// 与 SessionView.onGenericMotionEvent 保持一致：AXIS_VSCROLL > 0 = 向上
		if (vScroll != 0)
			onSessionViewScroll(vScroll > 0);
		if (hScroll != 0)
			onSessionViewHScroll(hScroll > 0);
		return true;
	}

	// Forwards an Android hardware-keyboard event into the session.
	public boolean onAndroidKeyEvent(KeyEvent event)
	{
		if (instance == 0)
			return false;
		// Read on every key, so a change in the settings applies without reconnecting.
		keyboardMapper.setPhysicalKeyboardDeviceLayout(
		    ApplicationSettingsActivity.getPhysicalKeyboardDeviceLayout(context));
		return keyboardMapper.processAndroidKeyEvent(event);
	}

	// Handles a long-press on the BACK key by disconnecting the active session.
	// Returns true if the event was consumed.
	public boolean onAndroidKeyLongPress(int keyCode)
	{
		if (instance == 0)
			return false;
		if (keyCode == KeyEvent.KEYCODE_BACK)
		{
			LibFreeRDP.disconnect(instance);
			return true;
		}
		return false;
	}

	// If the "use back as Alt+F4" preference is enabled, sends Alt+F4 and returns true.
	public boolean handleBackAsAltF4()
	{
		if (instance == 0)
			return false;
		if (!ApplicationSettingsActivity.getUseBackAsAltf4(context))
			return false;
		keyboardMapper.sendAltF4();
		return true;
	}

	public boolean isTouchPointerActive()
	{
		return touchPointerView.getVisibility() == View.VISIBLE;
	}

	public void setTouchPointerActive(boolean active)
	{
		if (active == isTouchPointerActive())
			return;
		if (active)
		{
			touchPointerView.setVisibility(View.VISIBLE);
			sessionView.setTouchPointerPadding(touchPointerView.getPointerWidth(),
			                                   touchPointerView.getPointerHeight());
		}
		else
		{
			touchPointerView.setVisibility(View.INVISIBLE);
			sessionView.setTouchPointerPadding(0, 0);
		}
	}

	// Toggles touch-pointer overlay visibility (driven by the menu).
	public void toggleTouchPointer()
	{
		if (touchPointerView.getVisibility() == View.VISIBLE)
		{
			touchPointerView.setVisibility(View.INVISIBLE);
			sessionView.setTouchPointerPadding(0, 0);
		}
		else
		{
			touchPointerView.setVisibility(View.VISIBLE);
			sessionView.setTouchPointerPadding(touchPointerView.getPointerWidth(),
			                                   touchPointerView.getPointerHeight());
		}
	}

	// ****************************************************************************
	// Private helpers

	// 把坐标收进远端画面范围。物理鼠标按住拖到窗口/画面外时，MotionEvent 会给出
	// 负坐标或超过画面宽高的值；native 侧 x/y 是无符号 16 位，-1 会变成 65535，
	// 远端光标会瞬间甩到右下角，松开时也会在错误的位置抬键。
	private int clampCoord(int v, int size)
	{
		if (size <= 0)
			return Math.max(0, v);
		if (v < 0)
			return 0;
		if (v >= size)
			return size - 1;
		return v;
	}

	/**
	 * 所有鼠标事件统一从这里下发：先夹紧坐标，再交给 native。
	 * 按键事件不在本方法里改标志；调用方先发一条纯 MOVE 定位，再发纯按键。
	 */
	private void sendCursor(int x, int y, int flags)
	{
		final long inst = instance;
		if (inst == 0)
			return;
		final Bitmap surface = bitmap;
		final int cx = clampCoord(x, surface != null ? surface.getWidth() : 0);
		final int cy = clampCoord(y, surface != null ? surface.getHeight() : 0);
		if (Log.isLoggable(TAG, Log.DEBUG))
			Log.d(TAG, "cursor x=" + cx + " y=" + cy + " flags=0x" + Integer.toHexString(flags));
		// 同步远端光标位置给画面层：指针捕获模式下要在画面上自己绘制光标，触摸/触控板
		// 移动远端光标时也要让绘制位置跟着走（滚轮不带动光标，跳过）。
		if (sessionView != null && !Mouse.isWheelFlags(flags))
		{
			sessionView.setRemoteCursorPosition(cx, cy);
			// 记录按下键的落点（左/右/中键 DOWN 都带 PTRFLAGS_DOWN，滚轮不带）：
			// 输入法弹出缩矮可视区时，onViewportChanged 用它决定把画面滚到哪里。
			if ((flags & Mouse.PTRFLAGS_DOWN) != 0)
				sessionView.setLastClickRemotePosition(cx, cy);
		}
		if (instance == inst)
			LibFreeRDP.sendCursorEvent(inst, cx, cy, flags);
	}

	private void sendDelayedMoveEvent(int x, int y)
	{
		final Bitmap surface = bitmap;
		x = clampCoord(x, surface != null ? surface.getWidth() : 0);
		y = clampCoord(y, surface != null ? surface.getHeight() : 0);
		final long now = SystemClock.uptimeMillis();
		final long elapsed = now - lastMoveSentTime;

		if (elapsed >= MOVE_EVENT_THROTTLE_MS)
		{
			// 窗口已过：立刻发送，并丢弃排队中的旧位置
			cancelDelayedMoveEvent();
			lastMoveSentTime = now;
			sendCursor(x, y, Mouse.getMoveEvent());
			return;
		}

		// 仍在节流窗口内：只记录最新位置，等待固定时间点统一发送。
		// 关键是不要重复 post —— 旧实现每次都 cancel 再重新排队，手指持续移动时
		// 发送会被一直推迟，表现出来就是光标"发涩"、跟手明显滞后。
		pendingMoveX = x;
		pendingMoveY = y;
		if (!handler.hasMessages(MSG_SEND_MOVE_EVENT))
		{
			final long delay = MOVE_EVENT_THROTTLE_MS - elapsed;
			handler.sendMessageDelayed(Message.obtain(null, MSG_SEND_MOVE_EVENT), delay);
		}
	}

	private void cancelDelayedMoveEvent()
	{
		handler.removeMessages(MSG_SEND_MOVE_EVENT);
	}

	// 手势结束或点击前补发排队中的最后位置：光标不会停在上一个节流点，
	// 下一次移动也不必再等满一个节流周期。
	private void flushPendingMove()
	{
		if (instance == 0 || !handler.hasMessages(MSG_SEND_MOVE_EVENT))
			return;
		cancelDelayedMoveEvent();
		lastMoveSentTime = 0;
		sendCursor(pendingMoveX, pendingMoveY, Mouse.getMoveEvent());
	}

	// 结果写进 reusedPoint 并返回同一个实例：调用方只在当下取 x/y，不会长期持有
	private Point mapScreenCoordToSessionCoord(int x, int y)
	{
		View container = scrollView.getChildCount() > 0 ? scrollView.getChildAt(0) : sessionView;
		// 只取一次 zoom：热路径里少两次 JNI/虚调用；用乘法代替两次除法
		final float zoom = sessionView.getZoom();
		final float invZoom = zoom > 0f ? 1f / zoom : 1f;
		int mappedX = Math.round((x - container.getLeft() + scrollView.getScrollX()) * invZoom);
		int mappedY = Math.round((y - container.getTop() + scrollView.getScrollY()) * invZoom);
		final Bitmap surface = bitmap;
		if (surface != null)
		{
			// 坐标范围是 0..width-1 / 0..height-1（之前允许等于 width/height，
			// 要靠 native/后续 sendCursor 再夹一次，容易出现 1px 越界抖动）
			final int w = surface.getWidth();
			final int h = surface.getHeight();
			if (mappedX < 0)
				mappedX = 0;
			else if (w > 0 && mappedX > w - 1)
				mappedX = w - 1;
			if (mappedY < 0)
				mappedY = 0;
			else if (h > 0 && mappedY > h - 1)
				mappedY = h - 1;
		}
		reusedPoint.x = mappedX;
		reusedPoint.y = mappedY;
		return reusedPoint;
	}

	private boolean isAutoScrollTouchPointer()
	{
		final long now = SystemClock.uptimeMillis();
		if (now - autoScrollCachedAt > 500)
		{
			autoScrollCached = ApplicationSettingsActivity.getAutoScrollTouchPointer(context);
			autoScrollCachedAt = now;
		}
		return autoScrollCached;
	}

	// ****************************************************************************
	// SessionView.SessionViewListener

	/**
	 * 物理鼠标在窗口里活动（悬停/按键/滚轮）：恢复系统鼠标光标，并把触控板覆盖层自带的
	 * 光标收起来，屏幕上同一时刻只显示一个指针（两种输入仍同时可用）。
	 */
	@Override public void onSessionViewMouseActivity()
	{
		if (touchPointerView != null)
			touchPointerView.setCursorVisible(false);
		if (sessionView != null)
			sessionView.setSystemCursorHidden(false);
	}

	@Override public void onSessionViewPointerCapture(boolean captured)
	{
		// 捕获只切换远端光标的驱动方式；画面位置完全不动，不做任何自动滚动。
	}

	@Override public void onSessionViewBeginTouch()
	{
		scrollView.setScrollEnabled(false);
	}

	@Override public void onSessionViewEndTouch()
	{
		scrollView.setScrollEnabled(true);
		flushPendingMove();
	}

	@Override public void onSessionViewLeftTouch(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		// 丢掉节流窗口里的旧位置；先单独发一条纯 MOVE 把远端光标定位到 (x,y)，再发按键。
		// 按键使用纯按键标志（不带 MOVE）：有的服务端实现不认 MOVE|BUTTON
		// 组合，一旦并进去，三种输入方式的"点击"会全部失效。
		cancelDelayedMoveEvent();
		sendCursor(x, y, Mouse.getMoveEvent());
		sendCursor(x, y, Mouse.getLeftButtonEvent(context, down));
	}

	@Override public void onSessionViewMiddleTouch(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		cancelDelayedMoveEvent();
		sendCursor(x, y, Mouse.getMoveEvent());
		sendCursor(x, y, Mouse.getMiddleButtonEvent(down));
	}

	@Override public void onSessionViewRightTouch(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		cancelDelayedMoveEvent();
		sendCursor(x, y, Mouse.getMoveEvent());
		sendCursor(x, y, Mouse.getRightButtonEvent(context, down));
	}

	@Override public void onSessionViewMove(int x, int y)
	{
		if (instance == 0)
			return;
		sendDelayedMoveEvent(x, y);
	}

	@Override public void onSessionViewMouseMove(int x, int y)
	{
		if (instance == 0)
			return;
		// 物理鼠标（含 ROM 把触摸板映射成鼠标的情况）采样率通常在 125Hz 以上，
		// 没必要每个采样点都发一个 fastpath 输入 PDU：和触控板共用同一个节流窗口，
		// 服务端收到的是 60Hz 的最新位置，肉眼无差别，小包数量减半。
		sendDelayedMoveEvent(x, y);
	}

	@Override public void onSessionViewScroll(boolean down)
	{
		if (instance == 0)
			return;
		// 滚轮事件本身不带 MOVE，远端按"当前光标位置"决定滚哪个窗口；
		// 先把节流窗口里还没发出去的最后位置补发掉，避免滚到上一个位置下面的窗口。
		flushPendingMove();
		sendCursor(0, 0, Mouse.getScrollEvent(context, down));
	}

	@Override public void onSessionViewHScroll(boolean right)
	{
		if (instance == 0)
			return;
		flushPendingMove();
		sendCursor(0, 0, Mouse.getHScrollEvent(context, right));
	}

	@Override public void onSessionViewToggleKeyboard()
	{
		toggleKeyboard();
	}

	/**
	 * 轻点画面时收起键盘。只在扩展键盘（Esc/Tab 那一排，与系统 IME 同步开关）可见时生效：
	 * 返回 true 让这次轻点被吞掉，避免收起键盘的同时误点远程界面。
	 */
	@Override public boolean onSessionViewTapDismissKeyboard()
	{
		return dismissKeyboardOnTap();
	}

	/** 触控板轻点同样先收键盘，这一下不再当左键发给远程。 */
	@Override public boolean onTouchPointerTapDismissKeyboard()
	{
		return dismissKeyboardOnTap();
	}

	private boolean dismissKeyboardOnTap()
	{
		if (keyboard == null || keyboard.getVisibility() != View.VISIBLE)
			return false;

		hideKeyboards();
		return true;
	}

	// ****************************************************************************
	// TouchPointerView.TouchPointerListener

	@Override public void onTouchPointerClose()
	{
		touchPointerView.setVisibility(View.INVISIBLE);
		sessionView.setTouchPointerPadding(0, 0);
	}

	@Override public void onTouchPointerLeftClick(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		cancelDelayedMoveEvent();
		Point p = mapScreenCoordToSessionCoord(x, y);
		sendCursor(p.x, p.y, Mouse.getMoveEvent());
		sendCursor(p.x, p.y, Mouse.getLeftButtonEvent(context, down));
	}

	@Override public void onTouchPointerRightClick(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		cancelDelayedMoveEvent();
		Point p = mapScreenCoordToSessionCoord(x, y);
		sendCursor(p.x, p.y, Mouse.getMoveEvent());
		sendCursor(p.x, p.y, Mouse.getRightButtonEvent(context, down));
	}

	@Override public void onTouchPointerMiddleClick(int x, int y, boolean down)
	{
		if (instance == 0)
			return;
		cancelDelayedMoveEvent();
		Point p = mapScreenCoordToSessionCoord(x, y);
		sendCursor(p.x, p.y, Mouse.getMoveEvent());
		sendCursor(p.x, p.y, Mouse.getMiddleButtonEvent(down));
	}

	@Override public void onTouchPointerMove(int x, int y)
	{
		if (instance == 0)
			return;
		Point p = mapScreenCoordToSessionCoord(x, y);
		// 触控板的光标移动同样走节流：手指 120Hz 采样时不必每个点都塞给 native，
		// 只保证每个节流窗口内发送最新位置，抬手前的最后一个位置也不会丢。
		sendDelayedMoveEvent(p.x, p.y);

		if (isAutoScrollTouchPointer() && !handler.hasMessages(MSG_SCROLLING_REQUESTED))
		{
			handler.sendEmptyMessageDelayed(MSG_SCROLLING_REQUESTED, SCROLLING_TIMEOUT);
		}
	}

	@Override public void onTouchPointerMoveEnd()
	{
		handler.removeMessages(MSG_SCROLLING_REQUESTED);
		flushPendingMove();
	}

	/** 手指在触控板覆盖层上操作：临时隐藏系统鼠标光标（覆盖层自带光标已显示）。 */
	@Override public void onTouchPointerFingerActive()
	{
		if (sessionView != null)
			sessionView.setSystemCursorHidden(true);
	}

	@Override public void onTouchPointerScroll(int amount)
	{
		if (instance == 0)
			return;
		flushPendingMove();
		sendCursor(0, 0, Mouse.getScrollEvent(context, amount));
	}

	@Override public void onTouchPointerHScroll(int amount)
	{
		if (instance == 0)
			return;
		flushPendingMove();
		sendCursor(0, 0, Mouse.getHScrollEvent(context, amount));
	}

	@Override public void onTouchPointerToggleKeyboard()
	{
		toggleKeyboard();
	}

	@Override public void onTouchPointerResetScrollZoom()
	{
		sessionView.setZoom(1.0f);
		scrollView.scrollTo(0, 0);
	}

	// ****************************************************************************
	// KeyboardMapper.KeyProcessingListener

	@Override public void processVirtualKey(int virtualKeyCode, boolean down)
	{
		if (instance == 0)
			return;
		LibFreeRDP.sendKeyEvent(instance, virtualKeyCode, down);
	}

	@Override public void processUnicodeKey(int unicodeKey)
	{
		if (instance == 0)
			return;
		if (LibFreeRDP.isUnicodeInputSupported(instance))
		{
			LibFreeRDP.sendUnicodeKeyEvent(instance, unicodeKey, true);
			LibFreeRDP.sendUnicodeKeyEvent(instance, unicodeKey, false);
		}
		else
			keyboardMapper.processUnicodeFallback(unicodeKey);
	}

	@Override public boolean isUnicodeInputSupported()
	{
		return instance != 0 && LibFreeRDP.isUnicodeInputSupported(instance);
	}

	@Override public void processKeyAsUnicode(int virtualKeyCode, int unicodeKey, int modmask)
	{
		if (instance == 0)
			return;
		LibFreeRDP.sendKeyAsUnicodeEvent(instance, virtualKeyCode, unicodeKey, modmask, true);
		LibFreeRDP.sendKeyAsUnicodeEvent(instance, virtualKeyCode, unicodeKey, modmask, false);
	}

	@Override public void switchKeyboard(int keyboardType)
	{
		switch (keyboardType)
		{
			case KeyboardMapper.KEYBOARD_TYPE_FUNCTIONKEYS:
				keyboard.selectPage(ExtendedKeyboardView.PAGE_SPECIAL);
				break;

			case KeyboardMapper.KEYBOARD_TYPE_NUMPAD:
				keyboard.selectPage(ExtendedKeyboardView.PAGE_NUM);
				break;

			default:
				break;
		}
	}

	@Override public void modifiersChanged()
	{
		keyboard.refreshModifiers();
	}

	// ****************************************************************************
	// ExtendedKeyboardView.Listener

	@Override public void onKey(int keycode)
	{
		keyboardMapper.processCustomKeyEvent(keycode);
	}

	@Override public void onKeyLock(int keycode)
	{
		keyboardMapper.processCustomKeyLock(keycode);
	}

	@Override public int getModifierState(int keycode)
	{
		return keyboardMapper.getModifierState(keycode);
	}

	@Override public void onExpandedChanged(boolean expanded)
	{
		// the expanded panel replaces the system IME; collapsing brings it back
		setSoftInputState(!expanded);
	}

	// ****************************************************************************
	// Internal delayed-event handler

	private class InputHandler extends Handler
	{
		InputHandler()
		{
			super(Looper.getMainLooper());
		}

		@Override public void handleMessage(Message msg)
		{
			switch (msg.what)
			{
				case MSG_SEND_MOVE_EVENT:
					if (instance == 0)
						break;
					lastMoveSentTime = SystemClock.uptimeMillis();
					sendCursor(pendingMoveX, pendingMoveY, Mouse.getMoveEvent());
					break;

				case MSG_SCROLLING_REQUESTED:
				{
					if (instance == 0)
						break;
					int scrollX = 0;
					int scrollY = 0;
					float[] pointerPos = touchPointerView.getPointerPosition();
					final int ow = touchPointerView.getWidth();
					final int oh = touchPointerView.getHeight();
					final int pw = touchPointerView.getPointerWidth();
					final int ph = touchPointerView.getPointerHeight();

					if (pointerPos[0] >= ow - pw - SCROLLING_EDGE_MARGIN)
						scrollX = SCROLLING_DISTANCE;
					else if (pointerPos[0] <= SCROLLING_EDGE_MARGIN)
						scrollX = -SCROLLING_DISTANCE;

					if (pointerPos[1] >= oh - ph - SCROLLING_EDGE_MARGIN)
						scrollY = SCROLLING_DISTANCE;
					else if (pointerPos[1] <= SCROLLING_EDGE_MARGIN)
						scrollY = -SCROLLING_DISTANCE;

					scrollView.scrollBy(scrollX, scrollY);

					final int maxX = sessionView.getWidth() - scrollView.getWidth();
					final int maxY = sessionView.getHeight() - scrollView.getHeight();
					if ((scrollX < 0 && scrollView.getScrollX() <= 0) ||
					    (scrollX > 0 && scrollView.getScrollX() >= maxX))
						scrollX = 0;
					if ((scrollY < 0 && scrollView.getScrollY() <= 0) ||
					    (scrollY > 0 && scrollView.getScrollY() >= maxY))
						scrollY = 0;

					if (scrollX != 0 || scrollY != 0)
						handler.sendEmptyMessageDelayed(MSG_SCROLLING_REQUESTED, SCROLLING_TIMEOUT);
					break;
				}
			}
		}
	}

	// ****************************************************************************
	// Pinch-to-zoom listener (wired into SessionView's ScaleGestureDetector)

	private class PinchZoomListener extends ScaleGestureDetector.SimpleOnScaleGestureListener
	{
		private float scaleFactor = 1.0f;

		@Override public boolean onScaleBegin(ScaleGestureDetector detector)
		{
			// 基准取视图当前比例，而不是上次累积值：面板上的「重置缩放」会把画面改回
			// 1.0，如果这里还从旧倍数继续乘，重置后再捏合会瞬间跳回之前的缩放
			scaleFactor = sessionView.getZoom();
			scrollView.setScrollEnabled(false);
			return true;
		}

		@Override public boolean onScale(ScaleGestureDetector detector)
		{
			// calc scale factor
			scaleFactor *= detector.getScaleFactor();
			scaleFactor = Math.max(SessionView.MIN_SCALE_FACTOR,
			                       Math.min(scaleFactor, SessionView.MAX_SCALE_FACTOR));
			sessionView.setZoom(scaleFactor);

			if (!sessionView.isAtMinZoom() && !sessionView.isAtMaxZoom())
			{
				// transform scroll origin to the new zoom space
				float transOriginX = scrollView.getScrollX() * detector.getScaleFactor();
				float transOriginY = scrollView.getScrollY() * detector.getScaleFactor();

				// transform center point to the zoomed space
				float transCenterX =
				    (scrollView.getScrollX() + detector.getFocusX()) * detector.getScaleFactor();
				float transCenterY =
				    (scrollView.getScrollY() + detector.getFocusY()) * detector.getScaleFactor();

				// scroll by the difference between the distance of the
				// transformed center/origin point and their old distance
				// (focusX/Y)
				scrollView.scrollBy((int)((transCenterX - transOriginX) - detector.getFocusX()),
				                    (int)((transCenterY - transOriginY) - detector.getFocusY()));
			}

			return true;
		}

		@Override public void onScaleEnd(ScaleGestureDetector de)
		{
			scrollView.setScrollEnabled(true);
		}
	}
}
