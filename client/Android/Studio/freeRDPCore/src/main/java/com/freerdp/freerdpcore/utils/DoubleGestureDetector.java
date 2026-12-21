/*
   2 finger gesture detector

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.utils;

import android.content.Context;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;

import com.freerdp.freerdpcore.utils.GestureDetector.OnGestureListener;

public class DoubleGestureDetector
{
	// timeout during that the second finger has to touch the screen before the double finger
	// detection is cancelled（放宽到 180ms，降低双指手势误取消）
	private static final long DOUBLE_TOUCH_TIMEOUT = 180;
	// timeout during that an UP event will trigger a single double touch event
	private static final long SINGLE_DOUBLE_TOUCH_TIMEOUT = 1000;
	// constants for Message.what used by GestureHandler below
	private static final int TAP = 1;
	// different detection modes
	private static final int MODE_UNKNOWN = 0;
	private static final int MODE_PINCH_ZOOM = 1;
	private static final int MODE_SCROLL = 2;
	private static final int SCROLL_SCORE_TO_REACH = 20;
	private final OnDoubleGestureListener mListener;
	private int mPointerDistanceSquare;
	private int mCurrentMode;
	private int mScrollDetectionScore;
	private ScaleGestureDetector scaleGestureDetector;
	private boolean mCancelDetection;
	private boolean mDoubleInProgress;
	// 双指整体（质心）位移超过该值即判定为“滑动”，而不是轻点。
	// 之前只靠 MOVE 事件计数，短距离快速滑动往往凑不够计数，抬手时被当成双指轻点 → 误弹右键。
	private float mDoubleMoveSlop;
	// 本次双指手势是否已经移动过（移动过的抬手不能再当轻点）
	private boolean mDoubleMoved;
	private GestureHandler mHandler;
	private MotionEvent mCurrentDownEvent;
	private MotionEvent mCurrentDoubleDownEvent;
	private MotionEvent mPreviousUpEvent;
	private MotionEvent mPreviousPointerUpEvent;
	/**
	 * Creates a GestureDetector with the supplied listener.
	 * You may only use this constructor from a UI thread (this is the usual situation).
	 *
	 * @param context  the application's context
	 * @param listener the listener invoked for all the callbacks, this must
	 *                 not be null.
	 * @throws NullPointerException if {@code listener} is null.
	 * @see android.os.Handler#Handler()
	 */
	public DoubleGestureDetector(Context context, Handler handler, OnDoubleGestureListener listener)
	{
		mListener = listener;
		init(context, handler);
	}

	private void init(Context context, Handler handler)
	{
		if (mListener == null)
		{
			throw new NullPointerException("OnGestureListener must not be null");
		}

		if (handler != null)
			mHandler = new GestureHandler(handler);
		else
			mHandler = new GestureHandler();

		// we use 1cm distance to decide between scroll and pinch zoom
		//  - first convert cm to inches
		//  - then multiply inches by dots per inch
		float distInches = 0.5f / 2.54f;
		float distPixelsX = distInches * context.getResources().getDisplayMetrics().xdpi;
		float distPixelsY = distInches * context.getResources().getDisplayMetrics().ydpi;

		mPointerDistanceSquare = (int)(distPixelsX * distPixelsX + distPixelsY * distPixelsY);

		mDoubleMoveSlop = ViewConfiguration.get(context).getScaledTouchSlop() * 2f;
	}

	/**
	 * Set scale gesture detector
	 *
	 * @param scaleGestureDetector
	 */
	public void setScaleGestureDetector(ScaleGestureDetector scaleGestureDetector)
	{
		this.scaleGestureDetector = scaleGestureDetector;
	}

	/** 当前是否处于有效的双指手势中（调用方据此屏蔽单指逻辑）。 */
	public boolean isDoubleInProgress()
	{
		return mDoubleInProgress && !mCancelDetection;
	}

	/**
	 * Analyzes the given motion event and if applicable triggers the
	 * appropriate callbacks on the {@link OnGestureListener} supplied.
	 *
	 * @param ev The current motion event.
	 * @return true if the {@link OnGestureListener} consumed the event,
	 * else false.
	 */
	public boolean onTouchEvent(MotionEvent ev)
	{
		boolean handled = false;
		final int action = ev.getAction();
		// dumpEvent(ev);

		switch (action & MotionEvent.ACTION_MASK)
		{
			case MotionEvent.ACTION_DOWN:
				if (mCurrentDownEvent != null)
					mCurrentDownEvent.recycle();
				if (mPreviousPointerUpEvent != null)
				{
					mPreviousPointerUpEvent.recycle();
					mPreviousPointerUpEvent = null;
				}

				mCurrentMode = MODE_UNKNOWN;
				mCurrentDownEvent = MotionEvent.obtain(ev);
				mCancelDetection = false;
				mDoubleInProgress = false;
				mDoubleMoved = false;
				mScrollDetectionScore = 0;
				handled = true;
				break;

			case MotionEvent.ACTION_POINTER_UP:
				if (mPreviousPointerUpEvent != null)
					mPreviousPointerUpEvent.recycle();
				mPreviousPointerUpEvent = MotionEvent.obtain(ev);
				break;

			case MotionEvent.ACTION_POINTER_DOWN:
				// more than 2 fingers down? cancel
				// 2nd finger touched too late? cancel
				if (ev.getPointerCount() > 2 ||
				    (ev.getEventTime() - mCurrentDownEvent.getEventTime()) > DOUBLE_TOUCH_TIMEOUT)
				{
					cancel();
					break;
				}

				// detection cancelled?
				if (mCancelDetection)
					break;

				// double touch gesture in progress
				mDoubleInProgress = true;
				mDoubleMoved = false;
				if (mCurrentDoubleDownEvent != null)
					mCurrentDoubleDownEvent.recycle();
				mCurrentDoubleDownEvent = MotionEvent.obtain(ev);

				// set detection mode to unknown and send a TOUCH timeout event to detect single
				// taps
				mCurrentMode = MODE_UNKNOWN;
				mHandler.removeMessages(TAP);
				mHandler.sendEmptyMessageDelayed(TAP, SINGLE_DOUBLE_TOUCH_TIMEOUT);

				handled |= mListener.onDoubleTouchDown(ev);
				break;

			case MotionEvent.ACTION_MOVE:

				// detection cancelled or not active?
				if (mCancelDetection || !mDoubleInProgress)
					break;

				// 有一根手指已经抬起、只剩一根时：如果剩下的手指还明显移动了，
				// 说明这不是一次双指轻点（不能抬手时误发右键）
				if (ev.getPointerCount() == 1)
				{
					if (mCurrentMode == MODE_UNKNOWN && !mDoubleMoved &&
					    mCurrentDoubleDownEvent != null)
					{
						final int id = ev.getPointerId(0);
						final int idx = mCurrentDoubleDownEvent.findPointerIndex(id);
						if (idx >= 0)
						{
							final float dx = ev.getX(0) - mCurrentDoubleDownEvent.getX(idx);
							final float dy = ev.getY(0) - mCurrentDoubleDownEvent.getY(idx);
							if (Math.hypot(dx, dy) > mDoubleMoveSlop)
								mDoubleMoved = true;
						}
						else
						{
							mDoubleMoved = true;
						}
					}
					break;
				}

				if (ev.getPointerCount() != 2)
					break;

				// determine mode
				if (mCurrentMode == MODE_UNKNOWN)
				{
					// 先看双指整体（质心）有没有真的移动：移动了就一定是滑动，绝不是轻点
					float downCx =
					    (mCurrentDoubleDownEvent.getX(0) + mCurrentDoubleDownEvent.getX(1)) / 2f;
					float downCy =
					    (mCurrentDoubleDownEvent.getY(0) + mCurrentDoubleDownEvent.getY(1)) / 2f;
					float cx = (ev.getX(0) + ev.getX(1)) / 2f;
					float cy = (ev.getY(0) + ev.getY(1)) / 2f;
					float travel = (float)Math.hypot(cx - downCx, cy - downCy);

					float downGap = (float)Math.hypot(
					    mCurrentDoubleDownEvent.getX(0) - mCurrentDoubleDownEvent.getX(1),
					    mCurrentDoubleDownEvent.getY(0) - mCurrentDoubleDownEvent.getY(1));
					float gap =
					    (float)Math.hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1));
					float gapChange = Math.abs(gap - downGap);

					if (travel > mDoubleMoveSlop)
					{
						// 两指间距变化明显大于整体位移 → 捏合缩放，否则 → 滚动
						if (gapChange > travel * 1.2f)
						{
							mDoubleMoved = true;
							mCurrentMode = MODE_PINCH_ZOOM;
							if (scaleGestureDetector != null)
							{
								handled |= scaleGestureDetector.onTouchEvent(mCurrentDownEvent);
								MotionEvent e = MotionEvent.obtain(ev);
								e.setAction(mCurrentDoubleDownEvent.getAction());
								handled |= scaleGestureDetector.onTouchEvent(e);
							}
						}
						else
						{
							mDoubleMoved = true;
							mCurrentMode = MODE_SCROLL;
							handled = mListener.onDoubleTouchScroll(mCurrentDoubleDownEvent, ev);
						}
						break;
					}

					// did the pointer distance change?
					if (pointerDistanceChanged(mCurrentDoubleDownEvent, ev))
					{
						mDoubleMoved = true;
						mCurrentMode = MODE_PINCH_ZOOM;
						if (scaleGestureDetector != null)
						{
							handled |= scaleGestureDetector.onTouchEvent(mCurrentDownEvent);
							MotionEvent e = MotionEvent.obtain(ev);
							e.setAction(mCurrentDoubleDownEvent.getAction());
							handled |= scaleGestureDetector.onTouchEvent(e);
						}
						break;
					}
					else
					{
						mScrollDetectionScore++;
						if (mScrollDetectionScore >= SCROLL_SCORE_TO_REACH)
						{
							mDoubleMoved = true;
							mCurrentMode = MODE_SCROLL;
						}
					}
				}

				switch (mCurrentMode)
				{
					case MODE_PINCH_ZOOM:
						if (scaleGestureDetector != null)
							handled |= scaleGestureDetector.onTouchEvent(ev);
						break;

					case MODE_SCROLL:
						handled = mListener.onDoubleTouchScroll(mCurrentDownEvent, ev);
						break;

					default:
						handled = true;
						break;
				}

				break;

			case MotionEvent.ACTION_UP:
				// 两根手指先后抬起的时间差不再作为取消条件：正常双指轻点两指
				// 很难在 180ms 内同时离开屏幕，之前会导致双指右键经常失效。
				// 只要两指期间没有拖动（mDoubleMoved 检查），仍是双指轻点。
				if (mPreviousPointerUpEvent != null)
				{
					mPreviousPointerUpEvent.recycle();
					mPreviousPointerUpEvent = null;
				}

				// detection cancelled or not active?
				if (mCancelDetection || !mDoubleInProgress)
					break;

				boolean hasTapEvent = mHandler.hasMessages(TAP);
				mHandler.removeMessages(TAP);
				MotionEvent currentUpEvent = MotionEvent.obtain(ev);
				// 只有“没移动过”的双指手势才可能是轻点；移动过一律不再发右键
				if (mCurrentMode == MODE_UNKNOWN && hasTapEvent && !mDoubleMoved)
					handled = mListener.onDoubleTouchSingleTap(mCurrentDoubleDownEvent);
				else if (mCurrentMode == MODE_PINCH_ZOOM)
					handled = scaleGestureDetector.onTouchEvent(ev);

				if (mPreviousUpEvent != null)
					mPreviousUpEvent.recycle();

				// Hold the event we obtained above - listeners may have changed the original.
				mPreviousUpEvent = currentUpEvent;
				handled |= mListener.onDoubleTouchUp(ev);
				break;

			case MotionEvent.ACTION_CANCEL:
				cancel();
				break;
		}

		if ((action == MotionEvent.ACTION_MOVE) && !handled)
			handled = true;

		return handled;
	}

	private void cancel()
	{
		mHandler.removeMessages(TAP);
		mCurrentMode = MODE_UNKNOWN;
		mCancelDetection = true;
		mDoubleInProgress = false;
	}

	// returns true of the distance between the two pointers changed
	private boolean pointerDistanceChanged(MotionEvent oldEvent, MotionEvent newEvent)
	{
		int deltaX1 = Math.abs((int)oldEvent.getX(0) - (int)oldEvent.getX(1));
		int deltaX2 = Math.abs((int)newEvent.getX(0) - (int)newEvent.getX(1));
		int distXSquare = (deltaX2 - deltaX1) * (deltaX2 - deltaX1);

		int deltaY1 = Math.abs((int)oldEvent.getY(0) - (int)oldEvent.getY(1));
		int deltaY2 = Math.abs((int)newEvent.getY(0) - (int)newEvent.getY(1));
		int distYSquare = (deltaY2 - deltaY1) * (deltaY2 - deltaY1);

		return (distXSquare + distYSquare) > mPointerDistanceSquare;
	}

	/**
	 * The listener that is used to notify when gestures occur.
	 * If you want to listen for all the different gestures then implement
	 * this interface. If you only want to listen for a subset it might
	 * be easier to extend {@link SimpleOnGestureListener}.
	 */
	public interface OnDoubleGestureListener {

		/**
		 * Notified when a multi tap event starts
		 */
		boolean onDoubleTouchDown(MotionEvent e);

		/**
		 * Notified when a multi tap event ends
		 */
		boolean onDoubleTouchUp(MotionEvent e);

		/**
		 * Notified when a tap occurs with the up {@link MotionEvent}
		 * that triggered it.
		 *
		 * @param e The up motion event that completed the first tap
		 * @return true if the event is consumed, else false
		 */
		boolean onDoubleTouchSingleTap(MotionEvent e);

		/**
		 * Notified when a scroll occurs with the initial on down {@link MotionEvent} and the
		 * current move {@link MotionEvent}. The distance in x and y is also supplied for
		 * convenience.
		 *
		 * @param e1        The first down motion event that started the scrolling.
		 * @param e2        The move motion event that triggered the current onScroll.
		 * @param distanceX The distance along the X axis that has been scrolled since the last
		 *                  call to onScroll. This is NOT the distance between {@code e1}
		 *                  and {@code e2}.
		 * @param distanceY The distance along the Y axis that has been scrolled since the last
		 *                  call to onScroll. This is NOT the distance between {@code e1}
		 *                  and {@code e2}.
		 * @return true if the event is consumed, else false
		 */
		boolean onDoubleTouchScroll(MotionEvent e1, MotionEvent e2);
	}

	/*
	private void dumpEvent(MotionEvent event) {
	       String names[] = { "DOWN" , "UP" , "MOVE" , "CANCEL" , "OUTSIDE" ,
	          "POINTER_DOWN" , "POINTER_UP" , "7?" , "8?" , "9?" };
	       StringBuilder sb = new StringBuilder();
	       int action = event.getAction();
	       int actionCode = action & MotionEvent.ACTION_MASK;
	       sb.append("event ACTION_" ).append(names[actionCode]);
	       if (actionCode == MotionEvent.ACTION_POINTER_DOWN
	             || actionCode == MotionEvent.ACTION_POINTER_UP) {
	          sb.append("(pid " ).append(
	          action >> MotionEvent.ACTION_POINTER_ID_SHIFT);
	          sb.append(")" );
	       }
	       sb.append("[" );
	       for (int i = 0; i < event.getPointerCount(); i++) {
	          sb.append("#" ).append(i);
	          sb.append("(pid " ).append(event.getPointerId(i));
	          sb.append(")=" ).append((int) event.getX(i));
	          sb.append("," ).append((int) event.getY(i));
	          if (i + 1 < event.getPointerCount())
	             sb.append(";" );
	       }
	       sb.append("]" );
	       Log.d("DoubleDetector", sb.toString());
	    }
	*/

	private class GestureHandler extends Handler
	{
		GestureHandler()
		{
			super();
		}

		GestureHandler(Handler handler)
		{
			super(handler.getLooper());
		}
	}
}
