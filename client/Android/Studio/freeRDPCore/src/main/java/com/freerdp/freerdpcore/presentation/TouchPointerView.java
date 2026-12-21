/*
   Android Touch Pointer view

   触控板模式的指针：只保留一个小光标，操作一律作用在光标位置（光标在哪里就点哪里）。

   手势（除“单指滑动”是相对移动光标外，其余与触摸模式完全一致）：
   - 单指滑动           → 相对移动光标（像实体触控板）
   - 单指轻点           → 光标位置左键单击（连点两次 = 双击）
   - 长按不动           → 光标位置右键
   - 长按后拖动         → 按住左键拖动（框选 / 拖文件）
   - 双指轻点           → 光标位置右键
   - 双指上下/左右滑动  → 滚轮 / 横向滚轮（无惯性）
   - 三指轻点           → 呼出 / 收起键盘

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz
   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.utils.Mouse;

import java.util.Arrays;

public class TouchPointerView extends FrameLayout
{
	// 长按/拖动模拟默认值（经实测最顺手），实际值从设置读取
	private static final int LONG_PRESS_DEFAULT_MS = 300;
	private static final float SCROLL_STEP_DP = 24f;
	private static final float THREE_FINGER_TAP_SLOP_DP = 24f;
	private static final float DRAG_START_DEFAULT_DP = 16f;
	private int longPressMs = LONG_PRESS_DEFAULT_MS;
	private float dragStartDp = DRAG_START_DEFAULT_DP;

	private ImageView cursor;
	// 物理鼠标在用的时候把自带光标收起来（系统光标已在显示）；手指再碰触控板自动恢复
	private boolean cursorHiddenByMouse = false;

	private TouchPointerListener listener = null;

	private float density;
	private int touchSlop;
	// 预存平方值：手势热路径里只做乘加，省掉每帧的 sqrt
	private float touchSlopSquared;
	private float dragStartSquared;

	// 鼠标灵敏度（触控板模式）：由「设置 - 操作与输入 - 鼠标灵敏度」决定，
	// 只缩放手指位移，不改变点击位置。每个手势开始时刷新一次，改完设置回到会话即生效。
	private float sensitivity = 1f;

	// ---- 手势状态机（按 pointerCount 显式追踪，避免各状态互相残留）----
	private static final int MODE_NONE = 0;
	private static final int MODE_SINGLE = 1;
	private static final int MODE_TWO = 2;
	private static final int MODE_TWO_TAIL = 3; // 双指抬起一根后，剩余手指吞掉直到 UP
	private static final int MODE_THREE = 4;
	private int gestureMode = MODE_NONE;

	// 单指状态
	private float downX, downY;
	private float lastX, lastY;
	private boolean singleMoved;
	private boolean longPressed;
	private boolean dragging;

	// 双指状态
	private boolean twoMoved;
	private float twoStartX, twoStartY;
	private float lastTwoX, lastTwoY;
	private float scrollAccumX, scrollAccumY;

	// 三指状态（轻点 = 键盘）
	private float threeStartX, threeStartY;
	private float threeMaxTravel;

	private int cursorTint;

	// 远端光标位图复用：RDP 光标形状切换很频繁（箭头 / 文本 / 手型 / 调整大小），
	// 尺寸不变时复用同一张 Bitmap 和 BitmapDrawable，避免每次切换都分配几十 KB
	// 再等 GC。只有尺寸变化（少见）才重建。
	private Bitmap remoteCursorBitmap;
	private BitmapDrawable remoteCursorDrawable;
	// 上一次已应用的远端光标状态：内容完全相同时连 setImageDrawable/setLayoutParams 都不做，
	// 避免每次光标消息都触发一轮 requestLayout。
	private int[] lastCursorPixels;
	private int lastCursorWidth, lastCursorHeight, lastCursorHotX, lastCursorHotY;
	private boolean cursorStateInitialized;
	private boolean lastCursorIsDefault;
	// 光标图片左上角相对热点(cursorX, cursorY)的偏移。远端光标的热点不一定在左上角
	// （Excel 的单元格十字光标热点在正中），移动时必须一直保留这个偏移，否则画面上的
	// 光标和实际点击位置会错位、每次刷新光标形状又跳回原位。
	private float cursorOffsetX, cursorOffsetY;
	private boolean cursorPositioned;

	private final Handler uiHandler = new Handler(Looper.getMainLooper());
	private final Runnable longPress = () ->
	{
		if (gestureMode != MODE_SINGLE || singleMoved)
			return;
		// 长按先只做标记，抬手时再决定：不动 = 右键、拖动 = 左键拖拽
		longPressed = true;
		performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
	};

	public TouchPointerView(Context context)
	{
		this(context, null);
	}

	public TouchPointerView(Context context, AttributeSet attrs)
	{
		this(context, attrs, 0);
	}

	public TouchPointerView(Context context, AttributeSet attrs, int defStyle)
	{
		super(context, attrs, defStyle);
		initTouchPointer(context);
	}

	private void initTouchPointer(Context context)
	{
		density = getResources().getDisplayMetrics().density;
		touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
		touchSlopSquared = (float)touchSlop * (float)touchSlop;
		refreshGestureSettings();
		cursorTint = ContextCompat.getColor(context, R.color.tp_icon);
		setClipChildren(false);

		LayoutInflater.from(context).inflate(R.layout.touch_pointer, this, true);
		cursor = findViewById(R.id.tp_cursor);
		// 默认箭头图标 ic_cursor 的尖端在 24x24 视口里的 (6, 2)，把图片左上角
		// 往左上偏移这么多，箭头尖才正好落在热点(cursorX, cursorY)上。
		final int size = getResources().getDimensionPixelSize(R.dimen.tp_cursor_size);
		cursorOffsetX = -6f / 24f * size;
		cursorOffsetY = -2f / 24f * size;
		lastCursorIsDefault = true;
		setClickable(true);
		setFocusable(true);
	}

	public void setTouchPointerListener(TouchPointerListener listener)
	{
		this.listener = listener;
	}

	/**
	 * 物理鼠标事件不归触控板覆盖层管：直接放行（返回 false），让父容器继续把它派发给
	 * 下面的 SessionView。这样"触控板模式"（覆盖层可见）和物理鼠标可以同时使用：
	 * 手指触摸 → 本类当触控板用；鼠标悬停/按键/滚轮 → 穿透到 SessionView 走鼠标逻辑。
	 */
	@Override public boolean dispatchTouchEvent(MotionEvent ev)
	{
		if (ev.isFromSource(InputDevice.SOURCE_MOUSE))
			return false;
		return super.dispatchTouchEvent(ev);
	}

	@Override public boolean dispatchGenericMotionEvent(MotionEvent ev)
	{
		if (ev.isFromSource(InputDevice.SOURCE_MOUSE))
			return false;
		return super.dispatchGenericMotionEvent(ev);
	}

	/** 物理鼠标在用时收起自带的触控板光标；手指触摸触控板时由 onTouchEvent 自动恢复。 */
	public void setCursorVisible(boolean visible)
	{
		cursorHiddenByMouse = !visible;
		if (cursor != null)
			cursor.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
	}

	/** 光标热点（箭头尖）所在的容器尺寸，用来给 SessionView 让出滚动边距。 */
	public int getPointerWidth()
	{
		return getResources().getDimensionPixelSize(R.dimen.tp_cursor_size);
	}

	public int getPointerHeight()
	{
		return getResources().getDimensionPixelSize(R.dimen.tp_cursor_size);
	}

	public float[] getPointerPosition()
	{
		// 返回热点坐标（与发送给远端的光标位置一致）
		return new float[] { cursorX, cursorY };
	}

	// -------------------------------------------------------------------------
	// 坐标：光标尖端 = (cursorX, cursorY)，也就是 View 的局部坐标

	private float cursorX, cursorY;

	// 热点坐标按需取整：单指拖动时每次 MOVE 都要用，别为此每次分配一个 int[2]
	private int hotspotX()
	{
		return Math.round(cursorX);
	}

	private int hotspotY()
	{
		return Math.round(cursorY);
	}

	private void moveCursor(float x, float y)
	{
		final float maxX = Math.max(0f, getWidth() - 1f);
		final float maxY = Math.max(0f, getHeight() - 1f);
		cursorX = clamp(x, 0f, maxX);
		cursorY = clamp(y, 0f, maxY);
		cursorPositioned = true;
		applyCursorPosition();
		if (listener != null)
			listener.onTouchPointerMove(hotspotX(), hotspotY());
	}

	private void applyCursorPosition()
	{
		if (cursor == null)
			return;
		cursor.setX(cursorX + cursorOffsetX);
		cursor.setY(cursorY + cursorOffsetY);
	}

	// 按灵敏度缩放手指位移：1.0 = 1:1 跟手，>1 更快，<1 更精细
	private void moveCursorBy(float dx, float dy)
	{
		if (dx == 0f && dy == 0f)
			return;
		if (sensitivity != 1f)
		{
			dx *= sensitivity;
			dy *= sensitivity;
		}
		moveCursor(cursorX + dx, cursorY + dy);
	}

	// 手势开始时刷新灵敏度/长按/拖动设置，避免每个 MOVE 事件都读设置
	private void refreshGestureSettings()
	{
		Context context = getContext();
		if (context == null)
			return;
		sensitivity = ApplicationSettingsActivity.getMouseSensitivityScale(context);
		longPressMs = ApplicationSettingsActivity.getLongPressTimeoutMs(context);
		dragStartDp = ApplicationSettingsActivity.getDragStartDp(context);
		final float dragStart = dragStartDp * density;
		dragStartSquared = dragStart * dragStart;
	}

	private static float clamp(float v, float min, float max)
	{
		if (max <= min)
			return v;
		return Math.max(min, Math.min(max, v));
	}

	private void sendLeft(boolean down)
	{
		if (listener != null)
			listener.onTouchPointerLeftClick(hotspotX(), hotspotY(), down);
	}

	private void sendRight(boolean down)
	{
		if (listener != null)
			listener.onTouchPointerRightClick(hotspotX(), hotspotY(), down);
	}

	private void sendMiddle(boolean down)
	{
		if (listener != null)
			listener.onTouchPointerMiddleClick(hotspotX(), hotspotY(), down);
	}

	private void tapLeft()
	{
		sendLeft(true);
		sendLeft(false);
	}

	private void tapRight()
	{
		sendRight(true);
		sendRight(false);
	}

	// -------------------------------------------------------------------------

	@Override protected void onLayout(boolean changed, int l, int t, int r, int b)
	{
		super.onLayout(changed, l, t, r, b);
		if (getWidth() <= 0 || getHeight() <= 0)
			return;
		if (!cursorPositioned)
		{
			moveCursor(getWidth() / 2f, getHeight() / 2f);
			return;
		}
		// 尺寸变化（旋转/分屏）后把热点收回到视图范围内
		final float cx = clamp(cursorX, 0f, Math.max(0f, getWidth() - 1f));
		final float cy = clamp(cursorY, 0f, Math.max(0f, getHeight() - 1f));
		if (cx != cursorX || cy != cursorY)
			moveCursor(cx, cy);
		else
			applyCursorPosition();
	}

@Override public boolean onTouchEvent(MotionEvent e)
	{
		if (!isEnabled())
			return false;

		final int action = e.getActionMasked();
		final int count = e.getPointerCount();

		// 手指一碰触控板：恢复自带光标，并通知会话临时隐藏系统鼠标光标（同一时刻只留一个指针）
		if (cursorHiddenByMouse)
			setCursorVisible(true);
		if (action == MotionEvent.ACTION_DOWN && listener != null)
			listener.onTouchPointerFingerActive();

		switch (action)
		{
			case MotionEvent.ACTION_DOWN:
				// 防御：上一次手势丢失 UP 时先收尾
				abortActiveGesture();
				gestureMode = MODE_SINGLE;
				downX = lastX = e.getX(0);
				downY = lastY = e.getY(0);
				singleMoved = false;
				longPressed = false;
				dragging = false;
				refreshGestureSettings();
				uiHandler.removeCallbacks(longPress);
				uiHandler.postDelayed(longPress, longPressMs);
				return true;

			case MotionEvent.ACTION_POINTER_DOWN:
				if (count >= 3)
				{
					cancelSingleForMulti();
					gestureMode = MODE_THREE;
					threeStartX = e.getX(0) + e.getX(1) + e.getX(2);
					threeStartY = e.getY(0) + e.getY(1) + e.getY(2);
					threeMaxTravel = 0f;
					return true;
				}
				if (count == 2)
				{
					cancelSingleForMulti();
					gestureMode = MODE_TWO;
					twoMoved = false;
					twoStartX = twoCenterX(e);
					twoStartY = twoCenterY(e);
					lastTwoX = twoStartX;
					lastTwoY = twoStartY;
					scrollAccumX = 0f;
					scrollAccumY = 0f;
					return true;
				}
				return true;

			case MotionEvent.ACTION_MOVE:
				if (gestureMode == MODE_THREE)
				{
					if (count >= 3)
					{
						final float cx = e.getX(0) + e.getX(1) + e.getX(2);
						final float cy = e.getY(0) + e.getY(1) + e.getY(2);
						final float travel =
						    (float)Math.hypot(cx - threeStartX, cy - threeStartY) / 3f;
						if (travel > threeMaxTravel)
							threeMaxTravel = travel;
					}
					return true;
				}
				if (gestureMode == MODE_TWO)
				{
					if (count < 2)
						return true;
					final float cx = twoCenterX(e);
					final float cy = twoCenterY(e);
					final float dx = cx - lastTwoX;
					final float dy = cy - lastTwoY;
					lastTwoX = cx;
					lastTwoY = cy;
					if (!twoMoved &&
					    Math.hypot(cx - twoStartX, cy - twoStartY) > touchSlop * 2f)
						twoMoved = true;
					// 竖向滚动优先，横向其次。完全跟手，无惯性。
					// Android 习惯：手指下滑 → 滚轮向上；手指上滑 → 滚轮向下
					scrollAccumY += dy / (SCROLL_STEP_DP * density);
					while (scrollAccumY >= 1f || scrollAccumY <= -1f)
					{
						final int notch = scrollAccumY > 0 ? -Mouse.WHEEL_DELTA : Mouse.WHEEL_DELTA;
						if (listener != null)
							listener.onTouchPointerScroll(notch);
						scrollAccumY -= Math.signum(scrollAccumY);
					}
					scrollAccumX += dx / (SCROLL_STEP_DP * density);
					while (scrollAccumX >= 1f || scrollAccumX <= -1f)
					{
						final int notch = scrollAccumX > 0 ? -Mouse.WHEEL_DELTA : Mouse.WHEEL_DELTA;
						if (listener != null)
							listener.onTouchPointerHScroll(notch);
						scrollAccumX -= Math.signum(scrollAccumX);
					}
					return true;
				}
				if (gestureMode == MODE_TWO_TAIL)
					return true;
				if (gestureMode == MODE_SINGLE && count == 1)
				{
					handleSingleMove(e);
					return true;
				}
				return true;

			case MotionEvent.ACTION_POINTER_UP:
				if (gestureMode == MODE_TWO)
				{
					// 双指轻点 = 右键（移动过的双指手势不算轻点）
					if (!twoMoved)
					{
						tapRight();
						twoMoved = true;
					}
					gestureMode = MODE_TWO_TAIL;
					return true;
				}
				return true;

			case MotionEvent.ACTION_UP:
				if (gestureMode == MODE_THREE)
				{
					final boolean tap = threeMaxTravel < THREE_FINGER_TAP_SLOP_DP * density;
					if (tap && listener != null)
						listener.onTouchPointerToggleKeyboard();
					finishGesture();
					return true;
				}
				if (gestureMode == MODE_TWO)
				{
					if (!twoMoved)
					{
						tapRight();
						twoMoved = true;
					}
					finishGesture();
					return true;
				}
				if (gestureMode == MODE_TWO_TAIL)
				{
					finishGesture();
					return true;
				}
				if (gestureMode == MODE_SINGLE)
					handleSingleUp();
				finishGesture();
				return true;

			case MotionEvent.ACTION_CANCEL:
				abortActiveGesture();
				return true;
		}
		return true;
	}

	private void handleSingleMove(MotionEvent e)
	{
		final float x = e.getX(0);
		final float y = e.getY(0);
		final float totalX = x - downX;
		final float totalY = y - downY;
		final float dx = x - lastX;
		final float dy = y - lastY;
		lastX = x;
		lastY = y;

		if (longPressed)
		{
			// 长按后拖动 = 按住左键拖拽；未超过阈值前不移动光标，防 Excel 右键后选区突跳
			if (!dragging && totalX * totalX + totalY * totalY > dragStartSquared)
			{
				dragging = true;
				sendLeft(true);
			}
			if (dragging)
				moveCursorBy(dx, dy);
			return;
		}

		if (!singleMoved)
		{
			if (totalX * totalX + totalY * totalY <= touchSlopSquared)
				return; // 轻点容差内，不移动光标
			singleMoved = true;
			uiHandler.removeCallbacks(longPress);
			// 越过阈值时把此前累积的位移一起补上，避免死区
			moveCursorBy(totalX, totalY);
		}
		else
		{
			// 单指滑动 = 相对移动光标（不按任何按键）
			moveCursorBy(dx, dy);
		}
	}

	private void handleSingleUp()
	{
		uiHandler.removeCallbacks(longPress);
		if (longPressed)
		{
			// 长按不动直接抬手 = 右键；长按后拖动 = 松开左键
			if (dragging)
				sendLeft(false);
			else
				tapRight();
			return;
		}
		if (!singleMoved)
		{
			// 轻点 = 光标位置左键单击（连点两次自然就是双击）
			if (listener != null && listener.onTouchPointerTapDismissKeyboard())
				return;
			tapLeft();
		}
	}

	private static float twoCenterX(MotionEvent e)
	{
		return e.getPointerCount() >= 2 ? (e.getX(0) + e.getX(1)) / 2f : e.getX(0);
	}

	private static float twoCenterY(MotionEvent e)
	{
		return e.getPointerCount() >= 2 ? (e.getY(0) + e.getY(1)) / 2f : e.getY(0);
	}

	private void cancelSingleForMulti()
	{
		uiHandler.removeCallbacks(longPress);
		if (dragging)
		{
			sendLeft(false);
			dragging = false;
		}
		singleMoved = true;
		longPressed = false;
	}

	private void finishGesture()
	{
		uiHandler.removeCallbacks(longPress);
		gestureMode = MODE_NONE;
		singleMoved = false;
		longPressed = false;
		dragging = false;
		twoMoved = false;
		if (listener != null)
			listener.onTouchPointerMoveEnd();
	}

	private void abortActiveGesture()
	{
		if (gestureMode == MODE_NONE)
			return;
		uiHandler.removeCallbacks(longPress);
		final boolean wasDragging = dragging;
		dragging = false;
		longPressed = false;
		singleMoved = false;
		twoMoved = false;
		gestureMode = MODE_NONE;
		if (wasDragging && listener != null)
			sendLeft(false);
		if (listener != null)
			listener.onTouchPointerMoveEnd();
	}

	private void cancelGestures()
	{
		// 可能在 onVisibilityChanged 早于字段初始化时被调用
		if (uiHandler == null)
			return;
		abortActiveGesture();
	}

	@Override protected void onDetachedFromWindow()
	{
		cancelGestures();
		super.onDetachedFromWindow();
	}

	@Override protected void onVisibilityChanged(View changedView, int visibility)
	{
		super.onVisibilityChanged(changedView, visibility);
		if (visibility == VISIBLE)
			setCursorVisible(true);
		else
			cancelGestures();
	}

	// Set the real remote cursor bitmap (null clears to the fallback); never recycled.
	// 真实远端光标按高度缩到 20dp 以内，保证“只留一个小光标”。
	public void setRemoteCursor(int[] pixels, int width, int height, int hotX, int hotY)
	{
		if (cursor == null)
			return;
		if (pixels == null || width <= 0 || height <= 0)
		{
			if (cursorStateInitialized && lastCursorIsDefault)
			{
				applyCursorPosition();
				return;
			}
			cursorStateInitialized = true;
			lastCursorIsDefault = true;
			lastCursorPixels = null;
			lastCursorWidth = lastCursorHeight = 0;
			lastCursorHotX = lastCursorHotY = 0;
			cursor.setImageResource(R.drawable.ic_cursor);
			ImageViewCompat.setImageTintList(cursor, ColorStateList.valueOf(cursorTint));
			final int s = getResources().getDimensionPixelSize(R.dimen.tp_cursor_size);
			ViewGroup.LayoutParams lp = cursor.getLayoutParams();
			if (lp.width != s || lp.height != s)
			{
				lp.width = s;
				lp.height = s;
				cursor.setLayoutParams(lp);
			}
			// 与 initTouchPointer 保持同一热点：ic_cursor 尖端在 (6,2)/24
			cursorOffsetX = -6f / 24f * s;
			cursorOffsetY = -2f / 24f * s;
			applyCursorPosition();
			return;
		}

		float target = 20f * density;
		float scale = target / height;
		if (scale > 1.5f)
			scale = 1.5f;
		final int scaledW = Math.max(1, Math.round(width * scale));
		final int scaledH = Math.max(1, Math.round(height * scale));

		final boolean same = cursorStateInitialized && !lastCursorIsDefault &&
		                     lastCursorWidth == width && lastCursorHeight == height &&
		                     lastCursorHotX == hotX && lastCursorHotY == hotY &&
		                     lastCursorPixels != null &&
		                     Arrays.equals(lastCursorPixels, pixels);
		if (!same)
		{
			cursorStateInitialized = true;
			lastCursorIsDefault = false;
			// 尺寸不变就复用同一张 Bitmap（setPixels 直接覆盖内容），
			// 只有光标尺寸变化时才重建位图与 Drawable。
			if (remoteCursorBitmap == null || remoteCursorBitmap.getWidth() != width ||
			    remoteCursorBitmap.getHeight() != height)
			{
				remoteCursorBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
				remoteCursorDrawable = new BitmapDrawable(getResources(), remoteCursorBitmap);
				remoteCursorDrawable.setFilterBitmap(false);
			}
			remoteCursorBitmap.setPixels(pixels, 0, width, 0, 0, width, height);

			ImageViewCompat.setImageTintList(cursor, null);
			cursor.setImageDrawable(remoteCursorDrawable);
			// setImageDrawable 在对象未变时不会触发重绘，内容已换必须手动刷新
			cursor.invalidate();
			ViewGroup.LayoutParams lp = cursor.getLayoutParams();
			if (lp.width != scaledW || lp.height != scaledH)
			{
				lp.width = scaledW;
				lp.height = scaledH;
				cursor.setLayoutParams(lp);
			}
			lastCursorPixels = pixels.clone();
			lastCursorWidth = width;
			lastCursorHeight = height;
			lastCursorHotX = hotX;
			lastCursorHotY = hotY;
			// 让位图的热点像素对齐到 cursorX / cursorY（移动时也要保持这个偏移）
			cursorOffsetX = -hotX * scale;
			cursorOffsetY = -hotY * scale;
		}
		applyCursorPosition();
	}

	// touch pointer listener - triggered when an action field is hit
	public interface TouchPointerListener
	{
		void onTouchPointerClose();

		void onTouchPointerLeftClick(int x, int y, boolean down);

		void onTouchPointerRightClick(int x, int y, boolean down);

		void onTouchPointerMiddleClick(int x, int y, boolean down);

		void onTouchPointerMove(int x, int y);

		void onTouchPointerMoveEnd();

		void onTouchPointerScroll(int amount);

		void onTouchPointerHScroll(int amount);

		void onTouchPointerToggleKeyboard();

		void onTouchPointerResetScrollZoom();

		/** 手指开始在触控板覆盖层上操作（用于临时隐藏系统鼠标光标）。 */
		void onTouchPointerFingerActive();

		/**
		 * 键盘展开时轻点了触控板：返回 true 表示这次点击已被消费（收起键盘，
		 * 不再向远程发左键）。键盘没展开时返回 false，点击照常下发。
		 */
		boolean onTouchPointerTapDismissKeyboard();
	}
}
