/*
   Android Session view

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.AttributeSet;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import androidx.annotation.NonNull;
import androidx.core.view.ViewConfigurationCompat;

import com.freerdp.freerdpcore.application.SessionState;

import java.util.Arrays;
import java.util.Stack;

public class SessionView extends View
{
	public static final float MAX_SCALE_FACTOR = 3.0f;
	// 下限放到 30%：「适应屏幕」在竖屏下可能只有 40% 左右，捏合不能被拦回去
	public static final float MIN_SCALE_FACTOR = 0.3f;
	private static final String TAG = "SessionView";
	private static final float SCALE_FACTOR_DELTA = 0.0001f;
	// 单指滑动：每滑过这么多 dp 发出一个滚轮刻度
	private static final float SCROLL_STEP_DP = 24f;
	// 单指手势分类：速度低于该值视为慢速拖动（移动光标），高于则视为快速滑动（滚轮+惯性）。
	// 之前固定 700px/s 太低（420dpi 下只有约 270dp/s），正常拖光标经常被误判成滚动，
	// 表现为画面乱滚、光标发涩。这里改成按 dp/s 计算（约 16cm/s）。
	private static final float SCROLL_SPEED_DP_S = 600f;
	// 长按后判定为左键拖拽的默认位移（dp），可在设置里调整
	private static final float LONG_PRESS_DRAG_START_DEFAULT_DP = 16f;
	// 连续申请指针捕获的最小间隔，避免系统拒绝捕获时每次悬停都重复请求
	private static final long CAPTURE_REQUEST_INTERVAL_MS = 500L;
	// fling 惯性衰减与停止阈值
	private static final float FLING_DECEL = 0.92f;
	private static final float FLING_MIN_SPEED_PX_S = 120f;
	private static final long FLING_FRAME_MS = 16L;
	private int width;
	private int height;
	private BitmapDrawable surface;
	private final Object regionLock = new Object();
	private Stack<Rect> invalidRegions;
	private int touchPointerPaddingWidth = 0;
	private int touchPointerPaddingHeight = 0;
	private SessionViewListener sessionViewListener = null;
	// 物理鼠标当前按下的键（MotionEvent.BUTTON_* 位掩码）。
	// 留着它是为了在指针跑出视图/窗口被系统收走时能补发抬起，否则远端会一直认为键按着。
	private int mouseButtonsDown = 0;
	private OnZoomChangedListener zoomChangedListener = null;
	private boolean railMode = false;
	// helpers for scaling gesture handling
	private float scaleFactor = 1.0f;
	private Matrix scaleMatrix;
	private Matrix invScaleMatrix;
	private RectF invalidRegionF;
	private SessionState currentSession;

	// Pixels of touchpad travel per wheel notch, and leftover between events.
	private float notchPxX = 1.0f;
	private float notchPxY = 1.0f;
	private float touchpadScrollX = 0;
	private float touchpadScrollY = 0;

	// 系统鼠标光标（PointerIcon）的期望图标与临时隐藏状态：
	// 手指操作触控板覆盖层时隐藏系统光标，物理鼠标一动就恢复，屏幕上同一时刻只留一个箭头。
	private PointerIcon wantedPointerIcon = null;
	private boolean systemCursorHidden = false;

	// ---- 物理鼠标指针捕获（相对鼠标模式）----
	// 物理鼠标进入会话后调用 requestPointerCapture()：系统光标隐藏，鼠标以相对位移
	// 直接交给本视图，屏幕上的指针由我们按远端坐标自己绘制。这样物理鼠标在屏幕任意
	// 位置（包括屏幕边缘、系统栏上方）都只驱动远端指针，不再被安卓本地接管。
	private boolean pointerCaptured = false;
	private boolean hasCursorPosition = false;
	private float capturedCursorX = 0f; // 远端坐标（浮点，慢速移动不丢精度）
	private float capturedCursorY = 0f;
	// 最近一次按下鼠标键的远端点：输入法弹出时用它把刚才点中的输入位置滚进可视区。
	// 不能用“最后一次手指 ACTION_DOWN”：物理鼠标/触控板点输入框时没有这个点，
	// 以前退回到“把画面底端贴到键盘上沿”，结果把刚点的中上部输入位置顶出屏幕。
	private float lastClickRemoteX = -1f;
	private float lastClickRemoteY = -1f;
	private Bitmap drawCursorBitmap = null; // 当前远端光标形状（已按 scaleFactor 缩放）
	private boolean drawDefaultArrow = true; // 还没收到远端光标形状时画默认箭头
	private Bitmap defaultCursorBitmap = null;
	private float defaultCursorHotX = 0f;
	private float defaultCursorHotY = 0f;
	private final Paint cursorDrawPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
	// 捕获模式下只重绘旧/新光标覆盖的小矩形，不再每帧整屏重画（高刷鼠标更顺滑）
	private final Rect cursorDirtyOld = new Rect();
	private final Rect cursorDirtyNew = new Rect();
	// 指针捕获两次请求的节流时间戳
	private long lastCaptureRequestMs = 0L;

	private int[] cursorPixels = null;
	private int cursorWidth = 0;
	private int cursorHeight = 0;
	private int cursorHotX = 0;
	private int cursorHotY = 0;
	// 上一张已生成的远端光标：内容没变就不必重建 Bitmap / PointerIcon
	private int[] lastCursorPixels = null;
	private int lastCursorWidth = 0;
	private int lastCursorHeight = 0;
	private int lastCursorHotX = 0;
	private int lastCursorHotY = 0;
	private float lastCursorScale = -1f;

	// 最近一次「单指点击」的落点（视图坐标系）。输入法弹出时用它把被键盘
	// 盖住的位置抬到可视区里；多指手势会把落点清掉，避免误用三指触摸的坐标。
	private float lastTapX = -1f;
	private float lastTapY = -1f;

	// 手势回调是热路径（60~120 次/秒）：坐标映射复用同一个数组，
	// 不再为每个事件复制一份 MotionEvent
	private final float[] mappedPoint = new float[2];
	private float density = 1f;
	private float touchSlopPx = 8f;
	// 一次触摸序列（从第一根手指 DOWN 到最后一根手指 UP/CANCEL）只配对一次
	// BeginTouch/EndTouch，避免双指/三指切换时漏发或重复发。
	private boolean touchSequenceActive = false;

	// ---- 触摸模式手势状态机（独立实现，不依赖 Android GestureDetector）----
	// 规则简单确定：
	// 1) 单指按下后 <500ms 内抬起且位移 < touchSlop → 左键单击（每次轻点都发一次点击，双击就是两次点击）
	// 2) 单指按下停留 >=500ms 不动 → 长按：抬手发右键；若拖动超过阈值则变成长按拖拽（左键按住 + 移动）
	// 3) 单指移动超过 touchSlop：按速度分为「移动光标」或「快速滑动=滚轮(+惯性)」
	// 4) 两指：双指滑动=滚轮；双指轻点=右键；捏合=缩放（交给系统 ScaleGestureDetector）
	// 5) 三指轻点=切换键盘
	private static final int TOUCH_MODE_NONE = 0;
	private static final int TOUCH_MODE_SINGLE = 1;
	private static final int TOUCH_MODE_TWO = 2;
	private static final int TOUCH_MODE_TWO_TAIL = 3; // 双指抬起一根后，剩余手指只做吞事件
	private static final int TOUCH_MODE_THREE = 4;
	private static final long LONG_PRESS_TIMEOUT_DEFAULT_MS = 300L;
	private static final float DOUBLE_FINGER_MOVE_SLOP_DP = 12f;
	private static final float THREE_FINGER_TAP_SLOP_DP = 24f;
	// 双击容错：两次轻点间隔不超过该值、落点距离不超过该值，就按双击处理，
	// 并且第二次点击吸附到第一次的点击坐标（Windows 默认双击位置容差只有 4px，
	// 触摸模式下手指两次落点哪怕差十几像素，不吸附就会被当成两次普通点击）。
	private static final long DOUBLE_TAP_TIMEOUT_DEFAULT_MS = 350L;
	private static final float DOUBLE_TAP_SLOP_DEFAULT_DP = 36f;
	// 实际使用的双击容错参数（每次 ACTION_DOWN 从设置读取，改设置后立即生效）
	private long doubleTapTimeoutMs = DOUBLE_TAP_TIMEOUT_DEFAULT_MS;
	private float doubleTapSlopPx = 0f;
	// 拖动模拟参数（每次 ACTION_DOWN 刷新）
	private long longPressTimeoutMs = LONG_PRESS_TIMEOUT_DEFAULT_MS;
	private float longPressDragStartPx = 0f;
	// 单次轻点允许的轻微滑动（快速点按时手指抖动），不会把轻点误判成拖光标；
	// 只对快速抬手放宽，慢速小幅拖动光标后抬手不会被误判成点击。
	private static final float TAP_MAX_SLOP_DP = 16f;
	private static final long TAP_MAX_DURATION_MS = 300L;

	private int touchMode = TOUCH_MODE_NONE;
	private final Handler touchHandler = new Handler(Looper.getMainLooper());
	private boolean singleLongPressed = false;
	private boolean singleDragging = false;
	private boolean singleClassified = false;
	private boolean singleScrolling = false;
	private float singleDownRawX = 0f;
	private float singleDownRawY = 0f;
	private float singleLastRawX = 0f;
	private float singleLastRawY = 0f;
	private int singleDownMappedX = 0;
	private int singleDownMappedY = 0;
	private int dragLastMappedX = 0;
	private int dragLastMappedY = 0;
	private long singleDownTime = 0L;
	private long singleLastMoveTime = 0L;
	private float singleVelX = 0f;
	private float singleVelY = 0f;
	// 上一次已发送轻点的位置与时间（用于双击吸附/容错）
	private long lastClickTapTimeMs = -1L;
	private int lastClickTapX = 0;
	private int lastClickTapY = 0;
	private boolean singleDoubleTapCandidate = false;
	private int doubleTapPrevX = 0;
	private int doubleTapPrevY = 0;

	private float twoStartCx = 0f;
	private float twoStartCy = 0f;
	private float twoLastCx = 0f;
	private float twoLastCy = 0f;
	private boolean twoMoved = false;
	private int twoDownMappedX = 0;
	private int twoDownMappedY = 0;
	// 双指滚动锚点：第一指落下/第二指加入时的位置，滚动开始前先把远端光标定到这里
	private int twoAnchorMappedX = 0;
	private int twoAnchorMappedY = 0;
	private boolean twoAnchorSent = false;

	private float threeStartCx = 0f;
	private float threeStartCy = 0f;
	private float threeMaxTravel = 0f;

	private float scrollAccumX = 0f;
	private float scrollAccumY = 0f;
	private float scrollStepPx = 1f;
	private final Handler flingHandler = new Handler(Looper.getMainLooper());
	private float flingVelX = 0f;
	private float flingVelY = 0f;
	private ScaleGestureDetector scaleGestureDetector = null;
	private final Runnable flingRunnable = new Runnable()
	{
		@Override public void run()
		{
			advanceFling();
		}
	};
	private final Runnable longPressRunnable = new Runnable()
	{
		@Override public void run()
		{
			if (touchMode == TOUCH_MODE_SINGLE && !singleClassified && !singleLongPressed)
			{
				singleLongPressed = true;
				singleDoubleTapCandidate = false;
				lastClickTapTimeMs = -1L;
				performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
			}
		}
	};
	public SessionView(Context context)
	{
		super(context);
		initSessionView(context);
	}

	public SessionView(Context context, AttributeSet attrs)
	{
		super(context, attrs);
		initSessionView(context);
	}

	public SessionView(Context context, AttributeSet attrs, int defStyle)
	{
		super(context, attrs, defStyle);
		initSessionView(context);
	}

	private void initSessionView(Context context)
	{
		// Ensure the view is focusable so the soft keyboard can attach to it (required for API 30+)
		setFocusable(true);
		setFocusableInTouchMode(true);

		invalidRegions = new Stack<>();
		ViewConfiguration vc = ViewConfiguration.get(context);
		touchSlopPx = vc.getScaledTouchSlop();
		notchPxX =
		    Math.max(1.0f, ViewConfigurationCompat.getScaledHorizontalScrollFactor(vc, context));
		notchPxY =
		    Math.max(1.0f, ViewConfigurationCompat.getScaledVerticalScrollFactor(vc, context));

		scaleFactor = 1.0f;
		scaleMatrix = new Matrix();
		invScaleMatrix = new Matrix();
		invalidRegionF = new RectF();
		density = context.getResources().getDisplayMetrics().density;
		scrollStepPx = SCROLL_STEP_DP * density;
		if (scrollStepPx < 1f)
			scrollStepPx = 1f;
		refreshTouchSettings();
	}

	private void refreshTouchSettings()
	{
		Context context = getContext();
		if (context == null)
			return;
		doubleTapTimeoutMs = ApplicationSettingsActivity.getTouchDoubleTapTimeoutMs(context);
		doubleTapSlopPx = ApplicationSettingsActivity.getTouchDoubleTapSlopDp(context) * density;
		longPressTimeoutMs = ApplicationSettingsActivity.getLongPressTimeoutMs(context);
		longPressDragStartPx =
		    ApplicationSettingsActivity.getDragStartDp(context) * density;
	}

	/* External Mouse Hover */
	@Override public boolean onHoverEvent(MotionEvent event)
	{
		if (isPointerDevice(event))
			notifyMouseActivity();
		final int hoverAction = event.getActionMasked();
		if (hoverAction == MotionEvent.ACTION_HOVER_MOVE)
		{
			if (pointerCaptured)
			{
				// 已进入相对指针模式：绝不能再拿系统光标的绝对坐标去覆盖远端位置，
				// 否则某些 ROM 在捕获期间仍补发 hover 时，光标会被来回拽跳。
				return true;
			}
			// Handle hover move event
			// Perform actions based on the hover position (x, y)
			mapPoint(event, 0);
			sessionViewListener.onSessionViewMouseMove(mappedX(), mappedY());
			if (isPointerDevice(event))
			{
				capturedCursorX = clampRemoteX(mappedX());
				capturedCursorY = clampRemoteY(mappedY());
				hasCursorPosition = true;
				// 鼠标进入会话画面：申请指针捕获，之后改走 onCapturedPointerEvent
				maybeRequestPointerCapture();
			}
		}
		else if (hoverAction == MotionEvent.ACTION_HOVER_EXIT ||
		         hoverAction == MotionEvent.ACTION_CANCEL)
		{
			// 指针离开视图（拖到画面外、切前台、窗口失焦）时，按下的键不会再收到
			// ACTION_BUTTON_RELEASE。不补发抬起，远端就一只以为键是按着的，
			// 表现是"鼠标突然发僵、拖拽停不下来"。这里兜底释放。
			releaseStuckButtons();
		}
		// Return true to indicate that you've handled the event
		return true;
	}

	/**
	 * 补发所有按下中的键的抬起事件。用于指针离开视图、窗口失焦等拿不到真实抬起的情况。
	 * 坐标用最后一次映射到的位置，避免在无效坐标上发事件。
	 */
	private void releaseStuckButtons()
	{
		final int stuck = mouseButtonsDown;
		if (stuck == 0)
			return;
		mouseButtonsDown = 0;
		// 捕获模式下以虚拟远端光标位置为准；mappedPoint 可能是很久之前的 hover/touch 坐标
		final int x = hasCursorPosition ? Math.round(capturedCursorX) : mappedX();
		final int y = hasCursorPosition ? Math.round(capturedCursorY) : mappedY();
		if ((stuck & MotionEvent.BUTTON_PRIMARY) != 0)
			sessionViewListener.onSessionViewLeftTouch(x, y, false);
		if ((stuck & MotionEvent.BUTTON_SECONDARY) != 0)
			sessionViewListener.onSessionViewRightTouch(x, y, false);
		if ((stuck & MotionEvent.BUTTON_TERTIARY) != 0)
			sessionViewListener.onSessionViewMiddleTouch(x, y, false);
		sessionViewListener.onSessionViewEndTouch();
	}

	/** 只认左/右/中三键，其余（前进后退等）不参与会话，避免掩码被无关键污染。 */
	private static final int MOUSE_BUTTON_MASK =
	    MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY;

	/** 会话暂停 / 窗口失焦时由 SessionActivity 调用：把仍按着的鼠标键补发抬起。 */
	public void releaseMouseButtons()
	{
		releaseStuckButtons();
	}

	/**
	 * 物理鼠标：系统按"指针设备"派发事件（悬停移动走 hover，按键走
	 * BUTTON_PRESS/RELEASE 或带键位的 DOWN/UP），不能当手指手势处理。
	 * 只认 SOURCE_MOUSE：SOURCE_TOUCHPAD 的设备（外接触控板/桌面模式下被当成
	 * 触摸板的屏幕）事件仍按原来的路径走，不抢触摸/触控板的手势。
	 */
	private static boolean isPointerDevice(MotionEvent event)
	{
		return event.isFromSource(InputDevice.SOURCE_MOUSE);
	}

	/**
	 * 把"按键掩码"对齐到新的状态，只补发差值。
	 *
	 * <p>ACTION_BUTTON_PRESS/RELEASE 和 ACTION_DOWN/UP 两条通道都会走到这里，
	 * 所以同一个点击即使两条都收到也只发一次。
	 */
	private void syncMouseButtons(int newState, int x, int y)
	{
		if (x >= 0 && y >= 0)
		{
			capturedCursorX = clampRemoteX(x);
			capturedCursorY = clampRemoteY(y);
			hasCursorPosition = true;
		}
		newState &= MOUSE_BUTTON_MASK;
		final int previous = mouseButtonsDown & MOUSE_BUTTON_MASK;
		if (newState == previous)
			return;

		final int added = newState & ~previous;
		final int removed = previous & ~newState;

		if (previous == 0 && newState != 0)
			sessionViewListener.onSessionViewBeginTouch();

		mouseButtonsDown = newState;

		if ((removed & MotionEvent.BUTTON_PRIMARY) != 0)
			sessionViewListener.onSessionViewLeftTouch(x, y, false);
		if ((removed & MotionEvent.BUTTON_SECONDARY) != 0)
			sessionViewListener.onSessionViewRightTouch(x, y, false);
		if ((removed & MotionEvent.BUTTON_TERTIARY) != 0)
			sessionViewListener.onSessionViewMiddleTouch(x, y, false);
		if ((added & MotionEvent.BUTTON_PRIMARY) != 0)
			sessionViewListener.onSessionViewLeftTouch(x, y, true);
		if ((added & MotionEvent.BUTTON_SECONDARY) != 0)
			sessionViewListener.onSessionViewRightTouch(x, y, true);
		if ((added & MotionEvent.BUTTON_TERTIARY) != 0)
			sessionViewListener.onSessionViewMiddleTouch(x, y, true);

		if (newState == 0)
			sessionViewListener.onSessionViewEndTouch();
	}

	public void setScaleGestureDetector(ScaleGestureDetector scaleGestureDetector)
	{
		this.scaleGestureDetector = scaleGestureDetector;
	}

	public void setSessionViewListener(SessionViewListener sessionViewListener)
	{
		this.sessionViewListener = sessionViewListener;
	}

	public void addInvalidRegion(Rect invalidRegion)
	{
		if (invalidRegion == null)
			return;
		// called from the native render thread; guard the matrix and region stack
		synchronized (regionLock)
		{
			// correctly transform invalid region depending on current scaling
			invalidRegionF.set(invalidRegion);
			scaleMatrix.mapRect(invalidRegionF);
			invalidRegionF.roundOut(invalidRegion);
			invalidRegions.add(new Rect(invalidRegion));
		}
	}

	public void invalidateRegion()
	{
		// 一次刷新可能对应多个脏区（服务端会按小块推送）。全部取出合成一个外接矩形，
		// 一次 invalidate 完成，避免每个小块都各自触发一轮重绘调度。
		Rect union = null;
		synchronized (regionLock)
		{
			if (invalidRegions.isEmpty())
				return;
			while (!invalidRegions.isEmpty())
			{
				Rect region = invalidRegions.pop();
				if (union == null)
					union = region;
				else
					union.union(region);
			}
		}
		if (union != null)
			invalidate(union);
	}

	public void onSurfaceChange(SessionState session)
	{
		if (session == null || session.getSurface() == null)
			return;
		final BitmapDrawable nextSurface = session.getSurface();
		final Bitmap bitmap = nextSurface.getBitmap();
		if (bitmap == null)
			return;
		synchronized (regionLock)
		{
			surface = nextSurface;
			width = bitmap.getWidth();
			height = bitmap.getHeight();
			surface.setBounds(0, 0, width, height);
			// 1:1 时不需要双线性采样，关掉过滤可以省掉一次逐像素插值
			surface.setFilterBitmap(scaleFactor != 1.0f);
		}

		setMinimumWidth(width);
		setMinimumHeight(height);

		requestLayout();
		currentSession = session;
	}

	public float getZoom()
	{
		return scaleFactor;
	}

	/** 远程桌面的原始像素尺寸（不含手动缩放），用于计算「适应屏幕」比例。 */
	public int getRemoteWidth()
	{
		return width;
	}

	public int getRemoteHeight()
	{
		return height;
	}

	/** 最近一次单指点击的落点（本视图坐标），没有则返回 -1。 */
	public float getLastTapY()
	{
		return lastTapY;
	}

	public void setRailMode(boolean rail)
	{
		if (railMode == rail)
			return;
		railMode = rail;
		invalidate();
	}

	public interface OnZoomChangedListener
	{
		void onZoomChanged(float zoom);
	}

	public void setOnZoomChangedListener(OnZoomChangedListener l)
	{
		zoomChangedListener = l;
	}

	public void setZoom(float factor)
	{
		if (!Float.isFinite(factor) || factor <= 0f)
			return;
		factor = Math.max(MIN_SCALE_FACTOR, Math.min(factor, MAX_SCALE_FACTOR));
		final BitmapDrawable currentSurface;
		final boolean rescaleCursor;
		synchronized (regionLock)
		{
			scaleFactor = factor;
			scaleMatrix.setScale(scaleFactor, scaleFactor);
			invScaleMatrix.setScale(1.0f / scaleFactor, 1.0f / scaleFactor);
			currentSurface = surface;
			rescaleCursor = cursorPixels != null;
			if (currentSurface != null)
				currentSurface.setFilterBitmap(scaleFactor != 1.0f);
		}
		if (rescaleCursor)
			applyScaledCursor();

		if (zoomChangedListener != null)
			zoomChangedListener.onZoomChanged(scaleFactor);

		requestLayout();
	}

	public boolean isAtMaxZoom()
	{
		return (scaleFactor > (MAX_SCALE_FACTOR - SCALE_FACTOR_DELTA));
	}

	public boolean isAtMinZoom()
	{
		return (scaleFactor < (MIN_SCALE_FACTOR + SCALE_FACTOR_DELTA));
	}

	public boolean zoomIn(float factor)
	{
		boolean res = true;
		scaleFactor += factor;
		if (scaleFactor > (MAX_SCALE_FACTOR - SCALE_FACTOR_DELTA))
		{
			scaleFactor = MAX_SCALE_FACTOR;
			res = false;
		}
		setZoom(scaleFactor);
		return res;
	}

	public boolean zoomOut(float factor)
	{
		boolean res = true;
		scaleFactor -= factor;
		if (scaleFactor < (MIN_SCALE_FACTOR + SCALE_FACTOR_DELTA))
		{
			scaleFactor = MIN_SCALE_FACTOR;
			res = false;
		}
		setZoom(scaleFactor);
		return res;
	}

	public void setTouchPointerPadding(int width, int height)
	{
		touchPointerPaddingWidth = width;
		touchPointerPaddingHeight = height;
		requestLayout();
	}

	public int getTouchPointerPaddingWidth()
	{
		return touchPointerPaddingWidth;
	}

	public int getTouchPointerPaddingHeight()
	{
		return touchPointerPaddingHeight;
	}

	@Override public void onMeasure(int widthMeasureSpec, int heightMeasureSpec)
	{
		if (Log.isLoggable(TAG, Log.VERBOSE))
			Log.v(TAG, width + "x" + height);
		this.setMeasuredDimension((int)(width * scaleFactor) + touchPointerPaddingWidth,
		                          (int)(height * scaleFactor) + touchPointerPaddingHeight);
	}

	@Override protected void onDetachedFromWindow()
	{
		// 惯性滚动是 16ms 一轮的自循环：视图已经离开窗口（退出会话 / 重建界面）时
		// 必须停掉，否则 Runnable 会继续持有本 View 并往已销毁的会话发滚轮事件。
		stopFling();
		// 视图被移除时手指不会再有 UP：补发左键抬起并收尾本次触摸序列
		cancelTouchGesture(true);
		endTouchSequence();
		super.onDetachedFromWindow();
	}

	@Override public void onDraw(@NonNull Canvas canvas)
	{
		super.onDraw(canvas);

		canvas.save();
		synchronized (regionLock)
		{
			canvas.concat(scaleMatrix);
		}
		// 画面只有两种情况下才需要铺黑底：没有表面、或者缩放后没铺满视图（两侧留黑边）。
		// 1:1 时整屏都被位图覆盖，再刷一遍黑毫无意义，还会多一次全屏填充。
		final boolean notCovered =
		    surface == null || railMode || width * scaleFactor + 0.5f < getWidth() ||
		    height * scaleFactor + 0.5f < getHeight();
		if (notCovered)
			canvas.drawColor(Color.BLACK);
		if (!railMode && surface != null)
		{
			surface.draw(canvas);
		}
		canvas.restore();
		if (pointerCaptured && !systemCursorHidden && hasCursorPosition)
			drawCapturedCursor(canvas);
	}

	// perform mapping on the touch event's coordinates according to the current scaling
	// 结果写在 mappedPoint 里，调用方用 mappedX() / mappedY() 取整
	private void mapPoint(MotionEvent event, int pointerIndex)
	{
		mappedPoint[0] = event.getX(pointerIndex);
		mappedPoint[1] = event.getY(pointerIndex);
		synchronized (regionLock)
		{
			invScaleMatrix.mapPoints(mappedPoint);
		}
	}

	// 双指事件的坐标映射：取两指中点后映射（结果同样写进 mappedPoint）
	private void mapDoublePoint(MotionEvent event)
	{
		final int count = event.getPointerCount();
		float x = 0f;
		float y = 0f;
		if (count >= 2)
		{
			x = (event.getX(0) + event.getX(1)) / 2f;
			y = (event.getY(0) + event.getY(1)) / 2f;
		}
		mappedPoint[0] = x;
		mappedPoint[1] = y;
		synchronized (regionLock)
		{
			invScaleMatrix.mapPoints(mappedPoint);
		}
	}

	private int mappedX()
	{
		return (int)mappedPoint[0];
	}

	private int mappedY()
	{
		return (int)mappedPoint[1];
	}

	@Override public boolean onTouchEvent(MotionEvent event)
	{
		// Physical mouse events: bypass gesture detector entirely.
		// Buttons are handled in onGenericMotionEvent / onCapturedPointerEvent; hover moves
		// in onHoverEvent. Only ACTION_MOVE with a button held (drag) needs handling here.
		if (isPointerDevice(event))
		{
			notifyMouseActivity();
			int action = event.getActionMasked();
			// Some ROMs (e.g. HarmonyOS) deliver the wheel as a touch event.
			if (action == MotionEvent.ACTION_SCROLL)
				return onGenericMotionEvent(event);
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
			    event.getClassification() == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE)
			{
				handleTouchpadScroll(event);
				return true;
			}
			if (action == MotionEvent.ACTION_MOVE &&
			    (event.getButtonState() != 0 || mouseButtonsDown != 0))
			{
				// 按住鼠标键拖动 = 光标跟手移动。有的 ROM 在拖动中途的 MOVE 里
				// 把 buttonState 掉成 0，这里以自己记录的按键状态兜底，拖拽不会中途断掉。
				// 指针已被捕获时必须忽略这里：捕获模式下位置只能靠相对位移累加，
				// 拿绝对坐标覆盖会导致拖动时来回跳。
				if (!pointerCaptured)
				{
					mapPoint(event, 0);
					sessionViewListener.onSessionViewMouseMove(mappedX(), mappedY());
				}
				return true;
			}
			if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP)
			{
				// 点击的第二条通道：有设备/ROM 只发 DOWN/UP（键位在 getButtonState() 里，
				// 也有 ROM 把键位放在 getActionButton()，甚至两个都是 0）。
				// 两条通道都收到时靠掩码去重，只发一次。
				int state = event.getButtonState();
				if (action == MotionEvent.ACTION_DOWN && (state & MOUSE_BUTTON_MASK) == 0)
				{
					final int actionButton = event.getActionButton();
					state = (actionButton & MOUSE_BUTTON_MASK) != 0 ? actionButton
					                                                 : MotionEvent.BUTTON_PRIMARY;
				}
				if (pointerCaptured)
					syncMouseButtons(state, Math.round(capturedCursorX),
					                 Math.round(capturedCursorY));
				else
				{
					mapPoint(event, 0);
					syncMouseButtons(state, mappedX(), mappedY());
				}
				return true;
			}
			if (action == MotionEvent.ACTION_CANCEL)
			{
				// 手势被系统打断（来电、切应用）时同样收不到抬起，这里补发
				releaseStuckButtons();
				return true;
			}
			return true;
		}

		final int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN && !touchSequenceActive)
		{
			touchSequenceActive = true;
			if (sessionViewListener != null)
				sessionViewListener.onSessionViewBeginTouch();
		}
		final boolean res = handleFingerTouchEvent(event);
		if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
			endTouchSequence();
		return res;
	}

	private void endTouchSequence()
	{
		if (!touchSequenceActive)
			return;
		touchSequenceActive = false;
		if (sessionViewListener != null)
			sessionViewListener.onSessionViewEndTouch();
	}

	private boolean handleFingerTouchEvent(MotionEvent event)
	{
		final int action = event.getActionMasked();
		final int count = event.getPointerCount();

		// 记录单指落点：输入法弹出时靠它把被键盘盖住的位置抬进可视区。
		if (action == MotionEvent.ACTION_DOWN)
		{
			lastTapX = event.getX();
			lastTapY = event.getY();
		}
		else if (action == MotionEvent.ACTION_POINTER_DOWN && count > 1)
		{
			lastTapX = -1f;
			lastTapY = -1f;
		}

		// 缩放检测器：手指触摸事件统一喂给它（三指时取消，避免干扰）
		if (scaleGestureDetector != null && touchMode != TOUCH_MODE_THREE)
		{
			if (action == MotionEvent.ACTION_POINTER_DOWN && count >= 3)
			{
				MotionEvent cancel = cancelOf(event);
				scaleGestureDetector.onTouchEvent(cancel);
				cancel.recycle();
			}
			else
			{
				scaleGestureDetector.onTouchEvent(event);
			}
		}

		switch (action)
		{
			case MotionEvent.ACTION_DOWN:
				stopFling();
				// 防御：上一次手势如果没有正常收尾（极少数 ROM 丢 UP），先补抬起
				cancelTouchGesture(true);
				touchMode = TOUCH_MODE_SINGLE;
				scrollAccumX = 0f;
				scrollAccumY = 0f;
				singleLongPressed = false;
				singleDragging = false;
				singleClassified = false;
				singleScrolling = false;
				singleDownRawX = event.getX(0);
				singleDownRawY = event.getY(0);
				singleLastRawX = singleDownRawX;
				singleLastRawY = singleDownRawY;
				singleDownTime = event.getEventTime();
				singleLastMoveTime = singleDownTime;
				singleVelX = 0f;
				singleVelY = 0f;
				mapPoint(event, 0);
				singleDownMappedX = mappedX();
				singleDownMappedY = mappedY();
				dragLastMappedX = singleDownMappedX;
				dragLastMappedY = singleDownMappedY;
				// 双击判定：距上一次轻点不超过设置的时间容错且落点足够近，抬高容错并准备吸附坐标
				refreshTouchSettings();
				singleDoubleTapCandidate = false;
				if (doubleTapSlopPx > 0f && lastClickTapTimeMs >= 0 &&
				    singleDownTime >= lastClickTapTimeMs &&
				    singleDownTime - lastClickTapTimeMs <= doubleTapTimeoutMs &&
				    Math.hypot(singleDownMappedX - lastClickTapX,
				               singleDownMappedY - lastClickTapY) <= doubleTapSlopPx)
				{
					singleDoubleTapCandidate = true;
					doubleTapPrevX = lastClickTapX;
					doubleTapPrevY = lastClickTapY;
				}
				touchHandler.removeCallbacks(longPressRunnable);
				touchHandler.postDelayed(longPressRunnable, longPressTimeoutMs);
				return true;

			case MotionEvent.ACTION_POINTER_DOWN:
				if (count >= 3)
				{
					// 三指：取消单指/双指语义，进入三指轻点判定
					cancelTouchGesture(true);
					lastClickTapTimeMs = -1L;
					singleDoubleTapCandidate = false;
					touchMode = TOUCH_MODE_THREE;
					threeStartCx = centroidX(event, 3);
					threeStartCy = centroidY(event, 3);
					threeMaxTravel = 0f;
					return true;
				}
				if (count == 2)
				{
					// 第二根手指落下：取消单指（若正在拖拽则抬起左键），开始双指手势
					cancelSingleForMulti();
					touchMode = TOUCH_MODE_TWO;
					scrollAccumX = 0f;
					scrollAccumY = 0f;
					twoMoved = false;
					twoStartCx = centroidX(event, 2);
					twoStartCy = centroidY(event, 2);
					twoLastCx = twoStartCx;
					twoLastCy = twoStartCy;
					// 触摸模式是绝对定位：双指滚动必须以第一指位置为锚点，
					// 否则滚轮事件会作用在远端旧光标位置所在的窗口/单元格。
					mapPoint(event, 0);
					twoAnchorMappedX = mappedX();
					twoAnchorMappedY = mappedY();
					twoAnchorSent = false;
					mapDoublePoint(event);
					twoDownMappedX = mappedX();
					twoDownMappedY = mappedY();
					return true;
				}
				return true;

			case MotionEvent.ACTION_MOVE:
				if (touchMode == TOUCH_MODE_THREE)
				{
					if (count >= 3)
					{
						final float travel = (float)Math.hypot(centroidX(event, 3) - threeStartCx,
						                                       centroidY(event, 3) - threeStartCy);
						if (travel > threeMaxTravel)
							threeMaxTravel = travel;
					}
					return true;
				}
				if (touchMode == TOUCH_MODE_TWO)
				{
					if (count < 2)
						return true;
					final float cx = centroidX(event, 2);
					final float cy = centroidY(event, 2);
					if (!twoMoved)
					{
						final float travel =
						    (float)Math.hypot(cx - twoStartCx, cy - twoStartCy);
						if (travel > touchSlopPx * 2f)
							twoMoved = true;
					}
					final boolean zooming =
					    scaleGestureDetector != null && scaleGestureDetector.isInProgress();
					if (!zooming)
					{
						// 只有真正开始滑动才移动光标；双指轻点（右键）保持原行为，
						// 不会先闪跳到第一指再跳回两指中点。
						if (!twoAnchorSent && sessionViewListener != null &&
						    (cx != twoStartCx || cy != twoStartCy))
						{
							twoAnchorSent = true;
							sessionViewListener.onSessionViewMove(twoAnchorMappedX, twoAnchorMappedY);
						}
						// 未判定为移动前也累计，但累计不足 24dp 时不会发出刻度，不会误滚
						emitScrollDelta(cx - twoLastCx, cy - twoLastCy);
					}
					twoLastCx = cx;
					twoLastCy = cy;
					return true;
				}
				if (touchMode == TOUCH_MODE_TWO_TAIL)
					return true;
				if (touchMode == TOUCH_MODE_SINGLE && count == 1)
				{
					handleSingleMove(event);
					return true;
				}
				return true;

			case MotionEvent.ACTION_POINTER_UP:
				if (touchMode == TOUCH_MODE_TWO)
				{
					// 双指轻点（没移动过）在抬起第一根手指时发右键
					if (!twoMoved && sessionViewListener != null)
					{
						sessionViewListener.onSessionViewRightTouch(twoDownMappedX, twoDownMappedY,
						                                             true);
						sessionViewListener.onSessionViewRightTouch(twoDownMappedX, twoDownMappedY,
						                                             false);
					}
					touchMode = TOUCH_MODE_TWO_TAIL;
					return true;
				}
				return true;

			case MotionEvent.ACTION_UP:
				if (touchMode == TOUCH_MODE_THREE)
				{
					final boolean tap = threeMaxTravel < THREE_FINGER_TAP_SLOP_DP * density;
					if (tap && sessionViewListener != null)
						sessionViewListener.onSessionViewToggleKeyboard();
					lastClickTapTimeMs = -1L;
					singleDoubleTapCandidate = false;
					resetTouchState();
					return true;
				}
				if (touchMode == TOUCH_MODE_TWO)
				{
					if (!twoMoved && sessionViewListener != null)
					{
						sessionViewListener.onSessionViewRightTouch(twoDownMappedX, twoDownMappedY,
						                                             true);
						sessionViewListener.onSessionViewRightTouch(twoDownMappedX, twoDownMappedY,
						                                             false);
					}
					lastClickTapTimeMs = -1L;
					singleDoubleTapCandidate = false;
					resetTouchState();
					return true;
				}
				if (touchMode == TOUCH_MODE_TWO_TAIL)
				{
					lastClickTapTimeMs = -1L;
					singleDoubleTapCandidate = false;
					resetTouchState();
					return true;
				}
				if (touchMode == TOUCH_MODE_SINGLE)
					handleSingleUp(event);
				resetTouchState();
				return true;

			case MotionEvent.ACTION_CANCEL:
				cancelTouchGesture(true);
				lastClickTapTimeMs = -1L;
				singleDoubleTapCandidate = false;
				resetTouchState();
				return true;
		}
		return true;
	}

	private static float centroidX(MotionEvent e, int n)
	{
		final int c = Math.min(n, e.getPointerCount());
		float s = 0f;
		for (int i = 0; i < c; i++)
			s += e.getX(i);
		return c > 0 ? s / c : 0f;
	}

	private static float centroidY(MotionEvent e, int n)
	{
		final int c = Math.min(n, e.getPointerCount());
		float s = 0f;
		for (int i = 0; i < c; i++)
			s += e.getY(i);
		return c > 0 ? s / c : 0f;
	}

private void handleSingleMove(MotionEvent event)
	{
		final float x = event.getX(0);
		final float y = event.getY(0);
		final float totalDx = x - singleDownRawX;
		final float totalDy = y - singleDownRawY;
		final float totalDist = (float)Math.hypot(totalDx, totalDy);

		// 已进入长按状态：不动=右键；超过拖拽阈值后变为左键拖拽。
		// 必须放在速度分类之前：长按触发后再拖动，不能再被当成普通移动光标。
		if (singleLongPressed)
		{
			if (!singleDragging)
			{
				if (totalDist > longPressDragStartPx)
				{
					singleDragging = true;
					if (sessionViewListener != null)
					{
						sessionViewListener.onSessionViewLeftTouch(singleDownMappedX,
						                                            singleDownMappedY, true);
						mapPoint(event, 0);
						dragLastMappedX = mappedX();
						dragLastMappedY = mappedY();
						sessionViewListener.onSessionViewMove(dragLastMappedX, dragLastMappedY);
					}
				}
			}
			else if (sessionViewListener != null)
			{
				mapPoint(event, 0);
				dragLastMappedX = mappedX();
				dragLastMappedY = mappedY();
				sessionViewListener.onSessionViewMove(dragLastMappedX, dragLastMappedY);
			}
			singleLastRawX = x;
			singleLastRawY = y;
			return;
		}

		if (!singleClassified)
		{
			if (totalDist <= touchSlopPx)
				return; // 仍在轻点容差内，不移动光标，也不取消长按
			// 越过 touchSlop：取消长按判定
			singleClassified = true;
			touchHandler.removeCallbacks(longPressRunnable);

			final long dtMs = Math.max(event.getEventTime() - singleDownTime, 8L);
			final float speed = totalDist * 1000f / dtMs;
			if (speed > SCROLL_SPEED_DP_S * density)
			{
				singleScrolling = true;
				lastClickTapTimeMs = -1L;
				singleDoubleTapCandidate = false;
				emitScrollDelta(totalDx, totalDy);
				singleVelX = totalDx * 1000f / dtMs;
				singleVelY = totalDy * 1000f / dtMs;
			}
			else if (sessionViewListener != null)
			{
				mapPoint(event, 0);
				sessionViewListener.onSessionViewMove(mappedX(), mappedY());
			}
			singleLastRawX = x;
			singleLastRawY = y;
			singleLastMoveTime = event.getEventTime();
			return;
		}

		if (singleScrolling)
		{
			final float dx = x - singleLastRawX;
			final float dy = y - singleLastRawY;
			emitScrollDelta(dx, dy);
			final long dtMs = event.getEventTime() - singleLastMoveTime;
			if (dtMs >= 2L)
			{
				final float ivx = dx * 1000f / dtMs;
				final float ivy = dy * 1000f / dtMs;
				singleVelX = singleVelX * 0.5f + ivx * 0.5f;
				singleVelY = singleVelY * 0.5f + ivy * 0.5f;
			}
			singleLastMoveTime = event.getEventTime();
		}
		else if (sessionViewListener != null)
		{
			// 移动光标
			mapPoint(event, 0);
			sessionViewListener.onSessionViewMove(mappedX(), mappedY());
		}
		singleLastRawX = x;
		singleLastRawY = y;
	}

	private void handleSingleUp(MotionEvent event)
	{
		touchHandler.removeCallbacks(longPressRunnable);
		if (sessionViewListener == null)
			return;
		if (singleLongPressed)
		{
			lastClickTapTimeMs = -1L;
			singleDoubleTapCandidate = false;
			if (singleDragging)
			{
				mapPoint(event, 0);
				dragLastMappedX = mappedX();
				dragLastMappedY = mappedY();
				sessionViewListener.onSessionViewLeftTouch(dragLastMappedX, dragLastMappedY, false);
			}
			else
			{
				// 长按不动抬手 = 右键单击（坐标用按下点，不受抬手漂移影响）
				sessionViewListener.onSessionViewRightTouch(singleDownMappedX, singleDownMappedY,
				                                             true);
				sessionViewListener.onSessionViewRightTouch(singleDownMappedX, singleDownMappedY,
				                                             false);
			}
			return;
		}
		// 轻点：允许轻微手指滑动；若处于双击窗口内，则第二次点击吸附到第一次的坐标，
		// 这样即使两次落点差十几像素，Windows 也能可靠识别为双击。
		final float totalDx = event.getX(0) - singleDownRawX;
		final float totalDy = event.getY(0) - singleDownRawY;
		final float totalDist = (float)Math.hypot(totalDx, totalDy);
		final long pressDuration = event.getEventTime() - singleDownTime;
		final boolean withinDoubleTap =
		    singleDoubleTapCandidate && doubleTapSlopPx > 0f && lastClickTapTimeMs >= 0 &&
		    event.getEventTime() >= lastClickTapTimeMs &&
		    event.getEventTime() - lastClickTapTimeMs <= doubleTapTimeoutMs;
		final float normalSlop =
		    pressDuration <= TAP_MAX_DURATION_MS
		        ? Math.max(touchSlopPx, TAP_MAX_SLOP_DP * density)
		        : touchSlopPx;
		final float allowedSlop =
		    withinDoubleTap ? Math.max(normalSlop, doubleTapSlopPx) : normalSlop;
		if (!singleScrolling && !singleDragging && totalDist <= allowedSlop)
		{
			if (sessionViewListener.onSessionViewTapDismissKeyboard())
			{
				lastClickTapTimeMs = -1L;
				singleDoubleTapCandidate = false;
				return;
			}
			int x;
			int y;
			if (withinDoubleTap)
			{
				x = doubleTapPrevX;
				y = doubleTapPrevY;
			}
			else
			{
				mapPoint(event, 0);
				x = mappedX();
				y = mappedY();
			}
			sessionViewListener.onSessionViewLeftTouch(x, y, true);
			sessionViewListener.onSessionViewLeftTouch(x, y, false);
			lastClickTapTimeMs = event.getEventTime();
			lastClickTapX = x;
			lastClickTapY = y;
			singleDoubleTapCandidate = false;
			return;
		}
		lastClickTapTimeMs = -1L;
		singleDoubleTapCandidate = false;
		if (singleScrolling)
			startFling(singleVelX, singleVelY);
	}

	private void cancelSingleForMulti()
	{
		touchHandler.removeCallbacks(longPressRunnable);
		if (singleDragging && sessionViewListener != null)
			sessionViewListener.onSessionViewLeftTouch(dragLastMappedX, dragLastMappedY, false);
		// 单指正在惯性滚动时被第二根手指打断：停止惯性
		stopFling();
		singleClassified = false;
		singleScrolling = false;
		singleLongPressed = false;
		singleDragging = false;
		singleDoubleTapCandidate = false;
		lastClickTapTimeMs = -1L;
	}

	private void cancelTouchGesture(boolean releaseButton)
	{
		touchHandler.removeCallbacks(longPressRunnable);
		stopFling();
		if (releaseButton && singleDragging && sessionViewListener != null)
			sessionViewListener.onSessionViewLeftTouch(dragLastMappedX, dragLastMappedY, false);
		singleDragging = false;
		singleLongPressed = false;
		singleClassified = false;
		singleScrolling = false;
	}

	private void resetTouchState()
	{
		touchMode = TOUCH_MODE_NONE;
		singleDragging = false;
		singleLongPressed = false;
		singleClassified = false;
		singleScrolling = false;
		touchHandler.removeCallbacks(longPressRunnable);
	}

	private static MotionEvent cancelOf(MotionEvent event)
	{
		MotionEvent c = MotionEvent.obtain(event);
		c.setAction(MotionEvent.ACTION_CANCEL);
		return c;
	}

	// Handle physical touchpad two-finger scroll gesture.
	private void handleTouchpadScroll(MotionEvent event)
	{
		if (event.getActionMasked() != MotionEvent.ACTION_MOVE)
		{
			touchpadScrollX = 0;
			touchpadScrollY = 0;
			return;
		}

		touchpadScrollY += gestureDistance(event, MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE);
		while (Math.abs(touchpadScrollY) >= notchPxY)
		{
			final boolean down = touchpadScrollY > 0;
			touchpadScrollY += down ? -notchPxY : notchPxY;
			sessionViewListener.onSessionViewScroll(down);
		}

		touchpadScrollX += gestureDistance(event, MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE);
		while (Math.abs(touchpadScrollX) >= notchPxX)
		{
			final boolean right = touchpadScrollX > 0;
			touchpadScrollX += right ? -notchPxX : notchPxX;
			sessionViewListener.onSessionViewHScroll(right);
		}
	}

	// Sum batched historical and current sample deltas for a gesture axis.
	private static float gestureDistance(MotionEvent event, int axis)
	{
		float distance = 0;
		for (int i = 0; i < event.getHistorySize(); i++)
			distance += event.getHistoricalAxisValue(axis, 0, i);
		return distance + event.getAxisValue(axis);
	}

	// Handle all physical mouse buttons here; finger taps come via onSingleTapUp.
	@Override public boolean onGenericMotionEvent(MotionEvent event)
	{
		final boolean isPointer = event.isFromSource(InputDevice.SOURCE_CLASS_POINTER);
		if (!isPointer)
			return false;

		final boolean isMouse = isPointerDevice(event);
		if (isMouse)
		{
			notifyMouseActivity();
			maybeRequestPointerCapture();
		}
		int action = event.getActionMasked();

		if (isMouse && (action == MotionEvent.ACTION_BUTTON_PRESS ||
		                action == MotionEvent.ACTION_BUTTON_RELEASE))
		{
			final boolean down = action == MotionEvent.ACTION_BUTTON_PRESS;
			final int actionButton = event.getActionButton();
			final int next;
			if ((actionButton & MOUSE_BUTTON_MASK) != 0)
				next = down ? (mouseButtonsDown | actionButton) : (mouseButtonsDown & ~actionButton);
			else
				// 兜底：个别 ROM 在 ACTION_BUTTON_* 里不给 actionButton，
				// 只能以事件携带的完整按键状态为准（释放时通常为 0）。
				next = event.getButtonState();
			mapPoint(event, 0);
			syncMouseButtons(next, mappedX(), mappedY());
			return true;
		}

		if (action == MotionEvent.ACTION_SCROLL)
		{
			float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
			float hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
			// AXIS_VSCROLL > 0 = 滚轮向上（远离用户）。Mouse.getScrollEvent 里的
			// "反转滚动方向" 默认开启，onSessionViewScroll(true) 最终下发 +WHEEL_DELTA，
			// 在 RDP 线上就是"向上"（负值才带 WHEEL_NEGATIVE 位）；两侧方向约定一致。
			if (vScroll != 0)
				sessionViewListener.onSessionViewScroll(vScroll > 0);
			if (hScroll != 0)
				sessionViewListener.onSessionViewHScroll(hScroll > 0);
			return true;
		}

		return false;
	}

	// -------------------------------------------------------------------------
	// 物理鼠标指针捕获（相对模式）

	/**
	 * 物理鼠标进入会话且窗口有焦点时申请指针捕获；系统/弹窗不让捕获时静默跳过。
	 *
	 * <p>捕获后的鼠标事件在 ViewGroup 里只沿**焦点链**下发（ViewGroup.dispatchCapturedPointerEvent
	 * 找 mFocused），所以必须先保证焦点在本视图上；否则系统会隐藏光标，但相对位移全被
	 * 别的获焦视图吞掉，表现就是“光标没了、鼠标也不动”。
	 */
	private void maybeRequestPointerCapture()
	{
		if (pointerCaptured || hasPointerCapture())
			return;
		if (!isAttachedToWindow() || !hasWindowFocus())
			return;
		// 系统/弹窗拒绝捕获时不要每次 hover（120Hz）都重复申请：节流到 500ms 一次
		final long now = SystemClock.uptimeMillis();
		if (now - lastCaptureRequestMs < CAPTURE_REQUEST_INTERVAL_MS)
			return;
		if (!isFocused() && !requestFocus())
			return;
		if (!isFocused())
			return;
		lastCaptureRequestMs = now;
		requestPointerCapture();
	}

	@Override protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect)
	{
		super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
		// 焦点被别的控件拿走时捕获事件不会再送到本视图：交还指针，恢复系统光标
		if (!gainFocus && pointerCaptured)
			releaseMouseCapture();
	}

	/** 会话暂停 / 失焦时主动交还指针（系统在失焦时也会自动释放）。 */
	public void releaseMouseCapture()
	{
		if (hasPointerCapture())
			releasePointerCapture();
	}

	@Override public void onPointerCaptureChange(boolean hasCapture)
	{
		super.onPointerCaptureChange(hasCapture);
		final boolean changed = pointerCaptured != hasCapture;
		pointerCaptured = hasCapture;
		if (!changed)
			return;
		if (hasCapture)
		{
			Log.i(TAG, "pointer captured: relative mouse mode on");
			// 捕获开始前若还没记过位置（例如首个事件是滚轮/点击而不是悬停），
			// 从画面中心开始，保证立刻有一个可见的远端光标。
			if (!hasCursorPosition)
			{
				capturedCursorX = Math.max(0, pointerWidth() - 1) / 2f;
				capturedCursorY = Math.max(0, pointerHeight() - 1) / 2f;
				hasCursorPosition = true;
			}
			notifyMouseActivity();
			if (sessionViewListener != null)
			{
				sessionViewListener.onSessionViewMouseActivity();
				sessionViewListener.onSessionViewPointerCapture(true);
			}
		}
		else
		{
			Log.i(TAG, "pointer released: back to absolute");
			// 捕获丢失（弹窗/切后台/失焦）时收不到抬起，先补发，避免远端卡键
			releaseStuckButtons();
			if (sessionViewListener != null)
				sessionViewListener.onSessionViewPointerCapture(false);
		}
		invalidate();
	}

	/**
	 * 捕获后的鼠标事件：ACTION_MOVE 带相对位移（AXIS_RELATIVE_X/Y），按键/滚轮照常。
	 * 虚拟远端光标按相对位移累加，只受远端桌面边界限制，不再受手机屏幕边缘限制。
	 */
	@Override public boolean onCapturedPointerEvent(MotionEvent event)
	{
		if (!pointerCaptured)
		{
			pointerCaptured = hasPointerCapture();
			if (!pointerCaptured)
				return false;
		}
		notifyMouseActivity();
		final int action = event.getActionMasked();
		if (Log.isLoggable(TAG, Log.DEBUG))
			Log.d(TAG, "captured action=" + action + " rel=(" +
			              event.getAxisValue(MotionEvent.AXIS_RELATIVE_X) + "," +
			              event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y) + ") btnState=0x" +
			              Integer.toHexString(event.getButtonState()) + " actionBtn=0x" +
			              Integer.toHexString(event.getActionButton()));
		switch (action)
		{
			case MotionEvent.ACTION_MOVE:
			{
				final float dx = gestureDistance(event, MotionEvent.AXIS_RELATIVE_X);
				final float dy = gestureDistance(event, MotionEvent.AXIS_RELATIVE_Y);
				if (dx != 0f || dy != 0f)
					moveCapturedCursor(dx, dy);
				return true;
			}
			case MotionEvent.ACTION_BUTTON_PRESS:
			case MotionEvent.ACTION_BUTTON_RELEASE:
			{
				final boolean down = action == MotionEvent.ACTION_BUTTON_PRESS;
				final int actionButton = event.getActionButton();
				final int next;
				if ((actionButton & MOUSE_BUTTON_MASK) != 0)
					next = down ? (mouseButtonsDown | actionButton)
					            : (mouseButtonsDown & ~actionButton);
				else
					next = event.getButtonState();
				syncMouseButtons(next, Math.round(capturedCursorX), Math.round(capturedCursorY));
				return true;
			}
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_UP:
			{
				int state = event.getButtonState();
				if (action == MotionEvent.ACTION_DOWN && (state & MOUSE_BUTTON_MASK) == 0)
				{
					final int actionButton = event.getActionButton();
					state = (actionButton & MOUSE_BUTTON_MASK) != 0 ? actionButton
					                                                 : MotionEvent.BUTTON_PRIMARY;
				}
				syncMouseButtons(state, Math.round(capturedCursorX), Math.round(capturedCursorY));
				return true;
			}
			case MotionEvent.ACTION_SCROLL:
			{
				final float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
				final float hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
				if (vScroll != 0 && sessionViewListener != null)
					sessionViewListener.onSessionViewScroll(vScroll > 0);
				if (hScroll != 0 && sessionViewListener != null)
					sessionViewListener.onSessionViewHScroll(hScroll > 0);
				return true;
			}
			case MotionEvent.ACTION_CANCEL:
				releaseStuckButtons();
				return true;
			default:
				return true;
		}
	}

	private int pointerWidth()
	{
		return width > 0 ? width : getWidth();
	}

	private int pointerHeight()
	{
		return height > 0 ? height : getHeight();
	}

	private float clampRemoteX(float x)
	{
		final int rw = pointerWidth();
		if (rw <= 0)
			return Math.max(0f, x);
		if (x < 0f)
			return 0f;
		return Math.min(x, rw - 1f);
	}

	private float clampRemoteY(float y)
	{
		final int rh = pointerHeight();
		if (rh <= 0)
			return Math.max(0f, y);
		if (y < 0f)
			return 0f;
		return Math.min(y, rh - 1f);
	}

	/** 捕获模式下按相对位移移动虚拟远端光标：只夹在远端桌面边界内。 */
	private void moveCapturedCursor(float dxPx, float dyPx)
	{
		final int rw = pointerWidth();
		final int rh = pointerHeight();
		if (rw <= 0 || rh <= 0)
			return;
		final float inv = 1f / Math.max(0.01f, scaleFactor);
		float nx = capturedCursorX + dxPx * inv;
		float ny = capturedCursorY + dyPx * inv;
		if (nx < 0f)
			nx = 0f;
		else if (nx > rw - 1)
			nx = rw - 1;
		if (ny < 0f)
			ny = 0f;
		else if (ny > rh - 1)
			ny = rh - 1;
		if (nx == capturedCursorX && ny == capturedCursorY)
			return;
		final float oldX = capturedCursorX;
		final float oldY = capturedCursorY;
		capturedCursorX = nx;
		capturedCursorY = ny;
		hasCursorPosition = true;
		final int rx = Math.round(nx);
		final int ry = Math.round(ny);
		if (sessionViewListener != null)
			sessionViewListener.onSessionViewMouseMove(rx, ry);
		invalidateCursorMove(oldX, oldY, nx, ny);
	}

	/**
	 * 计算远端光标在视图里的外接矩形（考虑热点偏移）。
	 */
	private void getCursorViewBounds(float remoteX, float remoteY, Rect out)
	{
		final float vx = remoteX * scaleFactor;
		final float vy = remoteY * scaleFactor;
		final float left;
		final float top;
		final int w;
		final int h;
		if (drawCursorBitmap != null)
		{
			// 与 drawCapturedCursor 保持一致：位图已按 scaleFactor 缩放
			left = vx - cursorHotX * scaleFactor;
			top = vy - cursorHotY * scaleFactor;
			w = drawCursorBitmap.getWidth();
			h = drawCursorBitmap.getHeight();
		}
		else
		{
			final Bitmap bmp = getDefaultCursorBitmap();
			left = vx - defaultCursorHotX;
			top = vy - defaultCursorHotY;
			w = bmp.getWidth();
			h = bmp.getHeight();
		}
		out.set((int)Math.floor(left) - 1, (int)Math.floor(top) - 1,
		        (int)Math.ceil(left + w) + 1, (int)Math.ceil(top + h) + 1);
	}

	/**
	 * 捕获模式下光标移动时只重绘旧位置和新位置覆盖的小区域，而不是每帧整屏重画。
	 */
	private void invalidateCursorMove(float oldX, float oldY, float newX, float newY)
	{
		if (!pointerCaptured || systemCursorHidden || !hasCursorPosition)
			return;
		getCursorViewBounds(oldX, oldY, cursorDirtyOld);
		getCursorViewBounds(newX, newY, cursorDirtyNew);
		cursorDirtyOld.union(cursorDirtyNew);
		final int w = getWidth();
		final int h = getHeight();
		int l = Math.max(0, cursorDirtyOld.left);
		int t = Math.max(0, cursorDirtyOld.top);
		int r = Math.min(w, cursorDirtyOld.right);
		int b = Math.min(h, cursorDirtyOld.bottom);
		if (l < r && t < b)
			invalidate(l, t, r, b);
		else
			invalidate();
	}

	/**
	 * 输入管理器每发一次指针位置就同步过来：触摸/触控板模式也会移动远端光标，
	 * 这里保持虚拟光标位置一致，捕获模式下画出来的光标也就和远端实际位置一致。
	 * 捕获移动的取整回传（与当前浮点位置相差 &lt;1）保留原浮点值，避免慢速移动被取整吃掉。
	 */
	public void setRemoteCursorPosition(float x, float y)
	{
		if (pointerCaptured && hasCursorPosition &&
		    Math.abs(x - capturedCursorX) < 1f && Math.abs(y - capturedCursorY) < 1f)
			return;
		final float oldX = capturedCursorX;
		final float oldY = capturedCursorY;
		final boolean had = hasCursorPosition;
		capturedCursorX = clampRemoteX(x);
		capturedCursorY = clampRemoteY(y);
		hasCursorPosition = true;
		if (pointerCaptured)
		{
			if (had)
				invalidateCursorMove(oldX, oldY, capturedCursorX, capturedCursorY);
			else
				invalidate();
		}
	}

	/** 由输入管理器在按钮按下事件下发时记录（远端坐标）；touch / 触控板 / 物理鼠标共用。 */
	public void setLastClickRemotePosition(float remoteX, float remoteY)
	{
		lastClickRemoteX = remoteX;
		lastClickRemoteY = remoteY;
	}

	/** 最近一次按下鼠标键的远端点换算到本视图本地 y；还没点过返回 -1。 */
	public float getLastClickViewY()
	{
		return lastClickRemoteY < 0f ? -1f : lastClickRemoteY * scaleFactor;
	}

	/** 当前远端光标位置换算到本视图本地 y；没有位置信息返回 -1。 */
	public float getPointerViewY()
	{
		return hasCursorPosition ? capturedCursorY * scaleFactor : -1f;
	}

	private Bitmap getDefaultCursorBitmap()
	{
		if (defaultCursorBitmap == null)
		{
			final int size = Math.max(16, Math.round(24 * density));
			Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
			Canvas c = new Canvas(b);
			final float s = size / 24f;
			Path p = new Path();
			p.moveTo(1f * s, 1f * s);
			p.lineTo(1f * s, 17f * s);
			p.lineTo(5f * s, 13.5f * s);
			p.lineTo(8f * s, 20f * s);
			p.lineTo(11f * s, 18.5f * s);
			p.lineTo(8f * s, 12.5f * s);
			p.lineTo(14f * s, 12.5f * s);
			p.close();
			Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
			fill.setStyle(Paint.Style.FILL);
			fill.setColor(Color.WHITE);
			Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
			stroke.setStyle(Paint.Style.STROKE);
			stroke.setStrokeWidth(1.4f * s);
			stroke.setColor(Color.BLACK);
			c.drawPath(p, fill);
			c.drawPath(p, stroke);
			defaultCursorBitmap = b;
			defaultCursorHotX = 1f * s;
			defaultCursorHotY = 1f * s;
		}
		return defaultCursorBitmap;
	}

	/** 捕获模式下把远端光标画在画面上（系统光标此时已被指针捕获隐藏）。 */
	private void drawCapturedCursor(Canvas canvas)
	{
		final Bitmap bmp;
		final float hotX;
		final float hotY;
		if (drawCursorBitmap != null)
		{
			bmp = drawCursorBitmap;
			hotX = cursorHotX * scaleFactor;
			hotY = cursorHotY * scaleFactor;
		}
		else
		{
			// 还没收到远端光标形状（或服务端发了 SYSPTR_NULL）时始终画默认箭头：
			// 指针已被系统捕获隐藏，这里不画屏幕上就一个光标都没有了。
			bmp = getDefaultCursorBitmap();
			hotX = defaultCursorHotX;
			hotY = defaultCursorHotY;
		}
		final float vx = capturedCursorX * scaleFactor;
		final float vy = capturedCursorY * scaleFactor;
		canvas.drawBitmap(bmp, vx - hotX, vy - hotY, cursorDrawPaint);
	}

	public interface SessionViewListener
	{
		/** 物理鼠标在窗口里活动（悬停/按键/滚轮）。用于恢复系统光标并收起触控板自带光标。 */
		void onSessionViewMouseActivity();

		/** 指针捕获（相对鼠标模式）状态变化：true=已被本会话捕获，false=已交还系统。 */
		void onSessionViewPointerCapture(boolean captured);

		void onSessionViewBeginTouch();

		void onSessionViewEndTouch();

		void onSessionViewLeftTouch(int x, int y, boolean down);

		void onSessionViewMiddleTouch(int x, int y, boolean down);

		void onSessionViewRightTouch(int x, int y, boolean down);

		void onSessionViewMove(int x, int y);

		void onSessionViewMouseMove(int x, int y);

		void onSessionViewScroll(boolean down);

		void onSessionViewHScroll(boolean right);

		void onSessionViewToggleKeyboard();

		/**
		 * 键盘展开时轻点了画面：返回 true 表示这次点击已被消费（用于收起键盘，
		 * 不再把点击发给远程）。键盘没展开时返回 false，点击照常下发。
		 */
		boolean onSessionViewTapDismissKeyboard();
	}

	public void setRemoteCursor(int[] pixels, int width, int height, int hotX, int hotY)
	{
		if (pixels == null || width == 0 || height == 0)
		{
			cursorPixels = null;
			drawCursorBitmap = null;
			drawDefaultArrow = false;
			wantedPointerIcon = PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_NULL);
			applyWantedPointerIcon();
			if (pointerCaptured)
				invalidate();
			return;
		}
		cursorPixels = pixels;
		cursorWidth = width;
		cursorHeight = height;
		cursorHotX = hotX;
		cursorHotY = hotY;
		applyScaledCursor();
	}

	private void applyScaledCursor()
	{
		// 远端光标形状没变就不重建：每次重建要分配两张 Bitmap（宽×高的 ARGB）。
		// JNI 每次都会给一个新的 int[]，所以尺寸一致时比一次内容（32×32 量级，很便宜）。
		final boolean sameShape =
		    cursorHotX == lastCursorHotX && cursorHotY == lastCursorHotY &&
		    scaleFactor == lastCursorScale && cursorWidth == lastCursorWidth &&
		    cursorHeight == lastCursorHeight && lastCursorPixels != null &&
		    (cursorPixels == lastCursorPixels || Arrays.equals(cursorPixels, lastCursorPixels));
		if (!sameShape)
		{
			int scaledWidth = Math.max(1, (int)(cursorWidth * scaleFactor));
			int scaledHeight = Math.max(1, (int)(cursorHeight * scaleFactor));
			Bitmap bm =
			    Bitmap.createBitmap(cursorPixels, cursorWidth, cursorHeight, Bitmap.Config.ARGB_8888);
			Bitmap scaled = bm;
			if (scaledWidth != cursorWidth || scaledHeight != cursorHeight)
				scaled = Bitmap.createScaledBitmap(bm, scaledWidth, scaledHeight, true);
			PointerIcon icon =
			    PointerIcon.create(scaled, cursorHotX * scaleFactor, cursorHotY * scaleFactor);
			drawCursorBitmap = scaled;
			drawDefaultArrow = false;
			wantedPointerIcon = icon;
			applyWantedPointerIcon();
			if (pointerCaptured)
				invalidate();
			lastCursorPixels = cursorPixels;
			lastCursorWidth = cursorWidth;
			lastCursorHeight = cursorHeight;
			lastCursorHotX = cursorHotX;
			lastCursorHotY = cursorHotY;
			lastCursorScale = scaleFactor;
		}
	}

	public void setDefaultCursor()
	{
		drawCursorBitmap = null;
		drawDefaultArrow = true;
		wantedPointerIcon = PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_ARROW);
		applyWantedPointerIcon();
		if (pointerCaptured)
			invalidate();
	}

	private void applyWantedPointerIcon()
	{
		final PointerIcon icon;
		if (systemCursorHidden)
			icon = PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_NULL);
		else if (wantedPointerIcon != null)
			icon = wantedPointerIcon;
		else
			icon = PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_ARROW);
		setPointerIcon(icon);
	}

	/**
	 * 触控板覆盖层（自带光标）被手指操作时隐藏系统鼠标光标，避免屏幕同时出现两个箭头；
	 * 物理鼠标再动时由 onSessionViewMouseActivity 恢复成期望的远端光标图标。
	 */
	public void setSystemCursorHidden(boolean hidden)
	{
		if (systemCursorHidden == hidden)
			return;
		systemCursorHidden = hidden;
		applyWantedPointerIcon();
	}

	private void notifyMouseActivity()
	{
		if (sessionViewListener != null)
			sessionViewListener.onSessionViewMouseActivity();
	}

	// -------------------------------------------------------------------------
	// 单指滑动 → 滚轮；抬手后按速度补一段惯性滚动（fling）

	private void emitScrollDelta(float dx, float dy)
	{
		// 经 xrdp 实测：onSessionViewScroll(true)=滚轮向上、false=向下。
		// Android 习惯：手指上滑（dy<0）→ 滚轮向下；手指下滑（dy>0）→ 滚轮向上
		scrollAccumY += dy / scrollStepPx;
		while (scrollAccumY >= 1f || scrollAccumY <= -1f)
		{
			boolean wheelUp = scrollAccumY > 0;
			sessionViewListener.onSessionViewScroll(wheelUp);
			scrollAccumY -= Math.signum(scrollAccumY);
		}
		scrollAccumX += dx / scrollStepPx;
		while (scrollAccumX >= 1f || scrollAccumX <= -1f)
		{
			boolean right = scrollAccumX > 0;
			sessionViewListener.onSessionViewHScroll(right);
			scrollAccumX -= Math.signum(scrollAccumX);
		}
	}

	private void startFling(float velX, float velY)
	{
		stopFling();
		flingVelX = velX;
		flingVelY = velY;
		if (Math.hypot(flingVelX, flingVelY) < FLING_MIN_SPEED_PX_S)
			return;
		flingHandler.post(flingRunnable);
	}

	private void stopFling()
	{
		flingHandler.removeCallbacks(flingRunnable);
		flingVelX = 0f;
		flingVelY = 0f;
	}

	private void advanceFling()
	{
		final float dt = FLING_FRAME_MS / 1000f;
		// 手指速度方向 = 位移方向；emitScrollDelta 用的是手指位移语义
		emitScrollDelta(flingVelX * dt, flingVelY * dt);
		flingVelX *= FLING_DECEL;
		flingVelY *= FLING_DECEL;
		if (Math.hypot(flingVelX, flingVelY) < FLING_MIN_SPEED_PX_S)
		{
			stopFling();
			return;
		}
		flingHandler.postDelayed(flingRunnable, FLING_FRAME_MS);
	}

}
