/*
   Session control grip (card style)

   A very small translucent bar, magnetised to the screen edge: bottom-centre
   in portrait, right-centre in landscape. It is the only persistent control on
   the session screen.

   When the control panel opens the same bar does not disappear — it slides onto
   the panel's leading edge and becomes the panel's own handle: left-middle in
   landscape (the panel is a full-height right drawer), top-centre in portrait
   (the panel is a bottom sheet). Tapping it collapses the panel again, so the
   grip and the panel are one object, not two.

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import com.freerdp.freerdpcore.R;

public class SessionGripHandle
{
	private final Activity activity;
	private final View container;
	private final View bar;
	private int insetTop = 0;
	private int insetRight = 0;
	private int insetBottom = 0;
	private boolean visible = true;
	private boolean docked = false;

	public SessionGripHandle(Activity activity, Runnable onOpen)
	{
		this.activity = activity;

		container = activity.findViewById(R.id.floating_toolbar_container);
		bar = activity.findViewById(R.id.floating_toolbar_grip_bar);

		container.setOnClickListener(v -> {
			if (onOpen != null)
				onOpen.run();
		});

		applyOrientationLayout();

		ViewTreeObserver vto = container.getViewTreeObserver();
		vto.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
			@Override public void onGlobalLayout()
			{
				container.getViewTreeObserver().removeOnGlobalLayoutListener(this);
				position();
				View parent = (View)container.getParent();
				if (parent != null)
					parent.addOnLayoutChangeListener(
					    (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
						    if (right - left != oldRight - oldLeft ||
						        bottom - top != oldBottom - oldTop)
							    position();
					    });
			}
		});
	}

	/**
	 * 竖屏：底部正中一条很短的小横杠；横屏：右侧正中一条很短的小竖杠。
	 *
	 * 横杠 / 竖杠在触控容器里被推到贴边的一侧（bottom / end），这样容器整体
	 * 压到屏幕边缘时，肉眼看到的细条也是真正贴着边的，而不是浮在中间。
	 */
	public void applyOrientationLayout()
	{
		boolean landscape = activity.getResources().getConfiguration().orientation ==
		                    Configuration.ORIENTATION_LANDSCAPE;

		ViewGroup.LayoutParams lp = container.getLayoutParams();
		if (lp != null)
		{
			lp.width = dp(landscape ? 26 : 52);
			lp.height = dp(landscape ? 52 : 26);
			container.setLayoutParams(lp);
		}

		ViewGroup.LayoutParams bp = bar.getLayoutParams();
		if (bp instanceof FrameLayout.LayoutParams)
		{
			FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams)bp;
			flp.width = dp(landscape ? 4 : 34);
			flp.height = dp(landscape ? 34 : 4);
			flp.gravity = landscape
			                  ? (Gravity.END | Gravity.CENTER_VERTICAL)
			                  : (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
			bar.setLayoutParams(flp);
		}
		else if (bp != null)
		{
			bp.width = dp(landscape ? 4 : 34);
			bp.height = dp(landscape ? 34 : 4);
			bar.setLayoutParams(bp);
		}

		container.post(this::position);
	}

	public void setInsets(int left, int top, int right, int bottom)
	{
		insetTop = top;
		insetRight = right;
		insetBottom = bottom;
		container.post(this::position);
	}

	/** 面板打开：隐藏常驻拉手，面板上不再保留左侧/顶部的把手。 */
	public void dockToPanel()
	{
		docked = true;
		container.animate().cancel();
		container.setVisibility(View.GONE);
	}

	/** 面板关闭：常驻拉手回到屏幕边缘（横屏右侧 / 竖屏底部）。 */
	public void undock()
	{
		docked = false;
		container.animate().cancel();
		container.setAlpha(1f);
		container.setVisibility(View.VISIBLE);
		container.post(this::position);
	}

	private void position()
	{
		View parent = (View)container.getParent();
		if (parent == null)
			return;

		float w = container.getWidth();
		float h = container.getHeight();
		if (w <= 0 || h <= 0)
			return;

		boolean landscape = activity.getResources().getConfiguration().orientation ==
		                    Configuration.ORIENTATION_LANDSCAPE;

		if (docked)
		{
			// 面板尺寸与 SessionControlPanel 用的是同一套三分法，直接算即可，
			// 不必等面板完成布局，避免出现“先跳到旧位置再回弹”的闪动。
			int rootW = parent.getWidth();
			int rootH = parent.getHeight();

			float x;
			float y;
			if (landscape)
			{
				// 面板贴右、与屏幕等高：把手立在面板左边缘的中间
				float panelLeft = rootW - rootW / 3f;
				x = panelLeft - w + dp(2);
				y = (rootH - h) / 2f;
			}
			else
			{
				// 面板贴底、与屏幕等宽：把手横在面板上边缘的正中
				float panelTop = rootH - rootH / 3f;
				x = (rootW - w) / 2f;
				y = panelTop - h + dp(2);
			}
			container.setX(x);
			container.setY(y);
			return;
		}

		// 常驻态：细条紧贴屏幕（可用区）边缘，不留缝
		float x;
		float y;
		if (landscape)
		{
			x = parent.getWidth() - w - insetRight;
			float available = parent.getHeight() - insetTop - insetBottom;
			y = insetTop + Math.max(0, (available - h) / 2f);
		}
		else
		{
			x = Math.max(0, (parent.getWidth() - w) / 2f);
			y = parent.getHeight() - insetBottom - h;
		}
		container.setX(x);
		container.setY(y);
	}

	public void setVisible(boolean show, boolean animate)
	{
		if (visible == show)
			return;
		visible = show;

		container.animate().cancel();
		if (show)
		{
			container.setVisibility(View.VISIBLE);
			if (animate)
				container.setAlpha(0f);
			container.animate().alpha(1f).setDuration(animate ? 180 : 0).start();
		}
		else
		{
			container.animate()
			    .alpha(0f)
			    .setDuration(animate ? 120 : 0)
			    .withEndAction(() -> container.setVisibility(View.INVISIBLE))
			    .start();
		}
	}

	private int dp(int value)
	{
		return Math.round(value * activity.getResources().getDisplayMetrics().density);
	}
}
