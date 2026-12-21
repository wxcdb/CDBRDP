/*
   Session control panel (card style)

   One panel, two dock positions: the right edge in landscape (the bottom edge
   is where the Windows taskbar lives) and the bottom edge in portrait.
   Content is grouped: 输入 / 显示 / 画质与声音 / 网络 / 断开。
*/

package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;

import com.freerdp.freerdpcore.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SessionControlPanel
{
	public interface Listener
	{
		void onRequestExit();

		void onToggleKeyboard();

		void onResetZoom();

		/** 当前画面缩放比例（1.0 = 一个远程像素对一个屏幕像素），用于刷新按钮文案。 */
		float onQueryZoom();

		void onPointerModeChanged(boolean pointerMode);

		void onKeepScreenChanged(boolean keep);

		void onRotateScreen();

		/** 面板完全打开 / 完全关闭时回调，用来让右侧拉手让位或归位。 */
		void onPanelVisibilityChanged(boolean visible);

		/** "automatic" / "fitscreen" / "1280x1024" / "1920x1080" / "1920x1200"。 */
		void onResolutionPicked(String preset);

		/** 桌面缩放百分比（100 / 125 / ...），连接参数，需重连生效。 */
		void onDesktopScalePicked(int percent);

		void onH264Changed(boolean on);

		void onSoundChanged(boolean on);

		void onUdpChanged(boolean on);

		void onHudChanged(boolean on);
	}

	private static final String[] RESOLUTION_VALUES =
	    new String[] { "automatic", "fitscreen", "1280x1024", "1920x1080", "1920x1200" };

	/** 桌面缩放可选项（%）；当前值不在列表里时会自动补进列表。 */
	private static final int[] DESKTOP_SCALE_VALUES = new int[] { 100, 125, 150, 175, 200 };

	private final Activity activity;
	private final Listener listener;
	private final View root;
	private final View scrim;
	private final View scroll;
	private final View panel;
	private final TextView segTouch;
	private final TextView segPointer;
	private final TextView gestureHint;
	private final SwitchCompat switchKeep;
	private final SwitchCompat switchH264;
	private final SwitchCompat switchUdp;
	private final SwitchCompat switchHud;
	private final TextView valueResolution;
	private final TextView valueDesktopScale;
	private final TextView valueSound;
	private final TextView valueNetwork;
	private final TextView labelResetZoom;
	private final View panelDot;

	private boolean showing = false;
	private boolean pointerMode = false;
	private boolean sidePanel = false;
	private boolean released = false;
	private int animToken = 0;
	private Dialog chooserDialog = null;
	private int resolutionIndex = 0;
	private int desktopScale = 100;
	private boolean soundOn = true;
	private int screenW = 0;
	private int screenH = 0;

	public SessionControlPanel(Activity activity, Listener listener)
	{
		this.activity = activity;
		this.listener = listener;

		root = activity.findViewById(R.id.control_sheet_root);
		scrim = activity.findViewById(R.id.sheet_scrim);
		scroll = activity.findViewById(R.id.sheet_scroll);
		panel = activity.findViewById(R.id.sheet_panel);
		segTouch = activity.findViewById(R.id.segTouch);
		segPointer = activity.findViewById(R.id.segPointer);
		gestureHint = activity.findViewById(R.id.sheet_gesture_hint);
		switchKeep = activity.findViewById(R.id.switchKeepScreen);
		switchH264 = activity.findViewById(R.id.switchH264);
		switchUdp = activity.findViewById(R.id.switchUdp);
		switchHud = activity.findViewById(R.id.switchHud);
		valueResolution = activity.findViewById(R.id.valueResolution);
		valueDesktopScale = activity.findViewById(R.id.valueDesktopScale);
		valueSound = activity.findViewById(R.id.valueSound);
		valueNetwork = activity.findViewById(R.id.valueNetwork);
		labelResetZoom = activity.findViewById(R.id.label_reset_zoom);
		panelDot = activity.findViewById(R.id.panelDot);

		scrim.setOnClickListener(v -> hide());
		activity.findViewById(R.id.sheet_exit).setOnClickListener(v -> {
			hide();
			listener.onRequestExit();
		});
		activity.findViewById(R.id.sheet_keyboard).setOnClickListener(v -> {
			hide();
			listener.onToggleKeyboard();
		});

		// 旋转是“转过去”，不是“锁住”，所以点完就收起面板，让用户直接看到画面转过来
		activity.findViewById(R.id.sheet_rotate).setOnClickListener(v -> {
			hide();
			listener.onRotateScreen();
		});

		activity.findViewById(R.id.sheet_reset_zoom).setOnClickListener(v -> {
			listener.onResetZoom();
			// 缩放是同步生效的，点完立刻把文案切到另一态
			refreshZoomLabel();
		});

		segTouch.setOnClickListener(v -> setPointerMode(false, true));
		segPointer.setOnClickListener(v -> setPointerMode(true, true));

		activity.findViewById(R.id.rowResolution).setOnClickListener(v -> showResolutionDialog());
		activity.findViewById(R.id.rowDesktopScale).setOnClickListener(v -> showDesktopScaleDialog());
		activity.findViewById(R.id.rowSound).setOnClickListener(v -> showSoundDialog());

		bindSwitch(switchKeep, checked -> listener.onKeepScreenChanged(checked));
		bindSwitch(switchH264, checked -> listener.onH264Changed(checked));
		bindSwitch(switchUdp, checked -> listener.onUdpChanged(checked));
		bindSwitch(switchHud, checked -> listener.onHudChanged(checked));

		applyOrientationLayout();
		root.setVisibility(View.GONE);
	}

	private interface Checked
	{
		void onChecked(boolean checked);
	}

	private void bindSwitch(SwitchCompat button, Checked cb)
	{
		if (button == null)
			return;
		button.setOnCheckedChangeListener((buttonView, isChecked) -> {
			updateSwitchTint(buttonView, isChecked);
			if (buttonView.isPressed())
				cb.onChecked(isChecked);
		});
	}

	private int dp(int value)
	{
		return Math.round(value * activity.getResources().getDisplayMetrics().density);
	}

	/** 系统点按水波纹，让卡片里的行有按下的反馈。 */
	private int selectableItemBackground()
	{
		final android.util.TypedValue out = new android.util.TypedValue();
		activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true);
		return out.resourceId;
	}

	private interface Pick
	{
		void onPick(int index);
	}

	private void showResolutionDialog()
	{
		final String[] labels =
		    new String[] { activity.getString(R.string.cdb_resolution_follow, screenW, screenH),
			               activity.getString(R.string.resolution_fit), "1280 × 1024",
			               "1920 × 1080", "1920 × 1200" };
		showChooser(R.string.cdb_resolution_title, labels, resolutionIndex, which -> {
			hide();
			listener.onResolutionPicked(RESOLUTION_VALUES[which]);
		});
	}

	private void showDesktopScaleDialog()
	{
		final int current = desktopScale;
		final List<Integer> values = new ArrayList<>();
		for (int v : DESKTOP_SCALE_VALUES)
			values.add(v);
		if (!values.contains(current))
			values.add(current);
		Collections.sort(values);

		final String[] labels = new String[values.size()];
		int selected = 0;
		for (int i = 0; i < values.size(); i++)
		{
			labels[i] = values.get(i) + "%";
			if (values.get(i) == current)
				selected = i;
		}

		final int initial = selected;
		showChooser(R.string.cdb_panel_scale_title, labels, initial, which -> {
			final int percent = values.get(which);
			setDesktopScale(percent);
			if (listener != null)
				listener.onDesktopScalePicked(percent);
		});
	}

	/**
	 * 紧凑的选择卡片：宽度只占屏幕六成（上限 300dp），圆角白卡 + 选中行打勾，
	 * 取代原来那个横贯全屏、又宽又空的系统列表对话框。
	 */
	private void showChooser(int titleRes, String[] labels, int selected, Pick pick)
	{
		if (released || activity.isFinishing() || activity.isDestroyed())
			return;
		if (chooserDialog != null)
		{
			try
			{
				chooserDialog.dismiss();
			}
			catch (RuntimeException ignored)
			{
			}
			chooserDialog = null;
		}
		final int pad = dp(16);
		final LinearLayout card = new LinearLayout(activity);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundResource(R.drawable.cdb_bg_card);
		card.setPadding(dp(6), dp(14), dp(6), dp(8));

		final TextView title = new TextView(activity);
		title.setText(titleRes);
		title.setTextSize(14);
		title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
		title.setTextColor(ContextCompat.getColor(activity, R.color.cdb_text));
		title.setPadding(pad, 0, pad, dp(6));
		card.addView(title);

		final Dialog dialog = new Dialog(activity, R.style.Theme_CDB_Dialog);
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		dialog.setContentView(card);
		dialog.setCanceledOnTouchOutside(true);
		dialog.setOnDismissListener(d -> {
			if (chooserDialog == d)
				chooserDialog = null;
		});
		chooserDialog = dialog;

		for (int i = 0; i < labels.length; i++)
		{
			final int index = i;
			final boolean current = i == selected;

			final TextView row = new TextView(activity);
			row.setText(labels[i]);
			row.setTextSize(13);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setPadding(pad, 0, pad, 0);
			final LinearLayout.LayoutParams rowLp =
			    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
			rowLp.bottomMargin = dp(2);
			row.setLayoutParams(rowLp);
			if (current)
			{
				row.setTextColor(ContextCompat.getColor(activity, R.color.cdb_primary));
				row.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
				row.setBackgroundResource(R.drawable.cdb_bg_chooser_row);
				row.setCompoundDrawablePadding(dp(6));
				row.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.cdb_ic_check_small,
				                                                   0);
				row.setCompoundDrawableTintList(
				    ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.cdb_primary)));
			}
			else
			{
				row.setTextColor(ContextCompat.getColor(activity, R.color.cdb_text));
				row.setBackgroundResource(selectableItemBackground());
			}
			row.setOnClickListener(v -> {
				dialog.dismiss();
				if (!released)
					pick.onPick(index);
			});
			card.addView(row);
		}

		try
		{
			dialog.show();
		}
		catch (RuntimeException e)
		{
			chooserDialog = null;
			return;
		}

		final Window window = dialog.getWindow();
		if (window != null)
		{
			window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			final int screenW = activity.getResources().getDisplayMetrics().widthPixels;
			final int width = Math.min((int)(screenW * 0.62f), dp(300));
			window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
			window.setGravity(Gravity.CENTER);
		}
	}

	private void showSoundDialog()
	{
		final String[] labels =
		    new String[] { activity.getString(R.string.cdb_panel_sound_on),
			               activity.getString(R.string.cdb_panel_sound_off) };
		showChooser(R.string.cdb_panel_sound, labels, soundOn ? 0 : 1, which -> {
			final boolean on = which == 0;
			setSound(on);
			if (listener != null)
				listener.onSoundChanged(on);
		});
	}

	// -------------------------------------------------------------------------
	// 由 SessionActivity 在打开面板前填充当前值

	public void setResolutionLabel(String label)
	{
		if (valueResolution != null)
			valueResolution.setText(label);
	}

	/** 记下当前选中的预设，下次打开选择卡片时直接打勾。 */
	public void setResolutionSelection(String label, int index)
	{
		setResolutionLabel(label);
		resolutionIndex = Math.max(0, Math.min(RESOLUTION_VALUES.length - 1, index));
	}

	public void setDesktopScale(int percent)
	{
		desktopScale = percent;
		if (valueDesktopScale != null)
			valueDesktopScale.setText(percent + "%");
	}

	/** 当前画布尺寸，用于"跟随屏幕"那一行的说明文字。 */
	public void setScreenSize(int width, int height)
	{
		screenW = width;
		screenH = height;
	}

	public void setH264(boolean on)
	{
		if (switchH264 == null)
			return;
		if (switchH264.isChecked() != on)
			switchH264.setChecked(on);
		updateSwitchTint(switchH264, on);
	}

	public void setSound(boolean on)
	{
		soundOn = on;
		if (valueSound != null)
			valueSound.setText(on ? R.string.cdb_panel_sound_on : R.string.cdb_panel_sound_off);
	}

	public void setUdp(boolean on)
	{
		if (switchUdp == null)
			return;
		if (switchUdp.isChecked() != on)
			switchUdp.setChecked(on);
		updateSwitchTint(switchUdp, on);
	}

	public void setHud(boolean on)
	{
		if (switchHud == null)
			return;
		if (switchHud.isChecked() != on)
			switchHud.setChecked(on);
		updateSwitchTint(switchHud, on);
	}

	public void setNetworkStatus(String text, int dotColor)
	{
		if (valueNetwork != null)
			valueNetwork.setText(text);
		if (panelDot != null)
			panelDot.setBackgroundTintList(ColorStateList.valueOf(dotColor));
	}

	// -------------------------------------------------------------------------

	/**
	 * 横屏把面板贴到右侧竖排，竖屏贴到底部。
	 *
	 * 横屏是默认姿态，而屏幕底部正好是 Windows 的任务栏——面板从底部升起来
	 * 会把它整个盖住，所以横屏改用右侧抽屉，位置也和拉手一致。
	 */
	public void applyOrientationLayout()
	{
		boolean landscape = activity.getResources().getConfiguration().orientation ==
		                    Configuration.ORIENTATION_LANDSCAPE;
		sidePanel = landscape;

		if (!(scroll.getLayoutParams() instanceof FrameLayout.LayoutParams))
			return;

		FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)scroll.getLayoutParams();
		int screenW = root.getWidth();
		int screenH = root.getHeight();
		if (screenW <= 0 || screenH <= 0)
		{
			screenW = activity.getResources().getDisplayMetrics().widthPixels;
			screenH = activity.getResources().getDisplayMetrics().heightPixels;
		}

		if (landscape)
		{
			// 横屏：贴右，占屏宽三分之一，与屏幕等高
			lp.width = screenW / 3;
			lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
			lp.gravity = Gravity.END;
			lp.setMargins(0, 0, 0, 0);
			scroll.setBackgroundResource(R.drawable.cdb_bg_sheet_right);
			((LinearLayout)panel).setGravity(Gravity.CENTER_VERTICAL);
		}
		else
		{
			// 竖屏：贴底，占屏高三分之一，与屏幕等宽
			lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
			lp.height = screenH / 3;
			lp.gravity = Gravity.BOTTOM;
			lp.setMargins(0, 0, 0, 0);
			scroll.setBackgroundResource(R.drawable.cdb_bg_sheet_bottom);
			((LinearLayout)panel).setGravity(Gravity.TOP);
		}
		scroll.setLayoutParams(lp);

		if (!showing)
		{
			panel.setTranslationX(0f);
			panel.setTranslationY(0f);
		}
	}

	private void updateSwitchTint(CompoundButton button, boolean checked)
	{
		int off = ContextCompat.getColor(activity, R.color.cdb_chevron);
		button.setButtonTintList(new ColorStateList(
		    new int[][] { { android.R.attr.state_checked }, { -android.R.attr.state_checked } },
		    new int[] { ContextCompat.getColor(activity, R.color.cdb_primary), off }));
	}

	public void setPointerMode(boolean pointer, boolean notify)
	{
		pointerMode = pointer;
		segTouch.setBackgroundResource(pointer ? 0 : R.drawable.cdb_bg_segment_selected);
		segPointer.setBackgroundResource(pointer ? R.drawable.cdb_bg_segment_selected : 0);
		segTouch.setTextColor(ContextCompat.getColor(
		    activity, pointer ? R.color.cdb_text_2 : R.color.cdb_on_primary));
		segPointer.setTextColor(ContextCompat.getColor(
		    activity, pointer ? R.color.cdb_on_primary : R.color.cdb_text_2));
		if (gestureHint != null)
			gestureHint.setText(pointer ? R.string.cdb_panel_gesture_hint_pointer
			                            : R.string.cdb_panel_gesture_hint_touch);
		if (notify && listener != null)
			listener.onPointerModeChanged(pointer);
	}

	public boolean isPointerMode()
	{
		return pointerMode;
	}

	public void setKeepScreen(boolean keep)
	{
		if (switchKeep == null)
			return;
		if (switchKeep.isChecked() != keep)
			switchKeep.setChecked(keep);
		updateSwitchTint(switchKeep, keep);
	}

	public boolean isShowing()
	{
		return showing;
	}

	public void toggle()
	{
		if (showing)
			hide();
		else
			show();
	}

	/**
	 * 这个按钮有两态：100% 时显示「适应屏幕」（点一下把整个桌面缩进视口），
	 * 其它比例时显示「重置缩放」（点一下回到 100%）。这样它不会出现「点了没反应」。
	 */
	private void refreshZoomLabel()
	{
		if (labelResetZoom == null || listener == null)
			return;

		final boolean atOriginal = Math.abs(listener.onQueryZoom() - 1.0f) < 0.01f;
		labelResetZoom.setText(atOriginal ? R.string.cdb_sheet_fit_screen
		                                  : R.string.cdb_sheet_reset_zoom);
	}

	public void show()
	{
		if (released || showing)
			return;

		// Cancel any in-flight hide/show animations; bump token so stale end actions are ignored.
		final int token = ++animToken;
		root.animate().cancel();
		panel.animate().cancel();
		// 每次打开都按当前真实尺寸重算三分之一的宽 / 高
		applyOrientationLayout();
		refreshZoomLabel();
		showing = true;
		root.setVisibility(View.VISIBLE);
		root.setAlpha(0f);

		float travel = travelDistance();
		if (sidePanel)
		{
			panel.setTranslationX(travel);
			panel.setTranslationY(0f);
		}
		else
		{
			panel.setTranslationX(0f);
			panel.setTranslationY(travel);
		}

		root.animate().alpha(1f).setDuration(160).start();
		panel.animate().translationX(0f).translationY(0f).setDuration(220).start();
		if (listener != null && token == animToken)
			listener.onPanelVisibilityChanged(true);
	}

	public void hide()
	{
		if (released || !showing)
			return;
		showing = false;

		final int token = ++animToken;
		root.animate().cancel();
		panel.animate().cancel();
		float travel = travelDistance();
		root.animate().alpha(0f).setDuration(150).start();
		panel.animate()
		    .translationX(sidePanel ? travel : 0f)
		    .translationY(sidePanel ? 0f : travel)
		    .setDuration(180)
		    .withEndAction(() -> {
			    if (released || token != animToken || showing)
				    return;
			    root.setVisibility(View.GONE);
			    if (listener != null)
				    listener.onPanelVisibilityChanged(false);
		    })
		    .start();
	}

	/** 释放动画和选择对话框；Activity 销毁时调用，避免泄漏窗口。 */
	public void release()
	{
		if (released)
			return;
		released = true;
		animToken++;
		showing = false;
		if (root != null)
			root.animate().cancel();
		if (panel != null)
			panel.animate().cancel();
		if (chooserDialog != null)
		{
			try
			{
				chooserDialog.dismiss();
			}
			catch (RuntimeException ignored)
			{
			}
			chooserDialog = null;
		}
	}

	/** 收起时要移出屏幕的距离：横屏按面板宽度，竖屏按面板高度。 */
	private float travelDistance()
	{
		int screenW = root.getWidth() > 0 ? root.getWidth()
		                                  : activity.getResources().getDisplayMetrics().widthPixels;
		int screenH = root.getHeight() > 0
		                  ? root.getHeight()
		                  : activity.getResources().getDisplayMetrics().heightPixels;

		if (sidePanel)
		{
			int width = panel.getWidth();
			return width > 0 ? width : screenW / 3f;
		}

		int height = panel.getHeight();
		return height > 0 ? height : screenH / 3f;
	}
}
