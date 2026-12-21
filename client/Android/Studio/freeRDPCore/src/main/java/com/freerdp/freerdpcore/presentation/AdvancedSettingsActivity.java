/*
   card style advanced settings screen

   Replaces the previous PreferenceFragment based screen so that the whole
   settings flow uses the same card layout and Chinese copy.

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;

import com.freerdp.freerdpcore.R;

import java.io.File;

public class AdvancedSettingsActivity extends CdbBaseActivity
{
	private SharedPreferences prefs;
	private LinearLayout content;

	private TextView clientNameValue;
	private TextView idleValue;
	private TextView themeValue;
	private TextView fontScaleValue;
	private TextView pointerValue;
	private TextView mouseSensitivityValue;
	private TextView doubleTapTimeValue;
	private TextView doubleTapSlopValue;
	private TextView longPressValue;
	private TextView dragStartValue;
	private TextView resolutionValue;
	private TextView colorsValue;
	private SwitchCompat storageToggle;
	private boolean pendingStorageGrant;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		setContentView(R.layout.activity_advanced_settings);

		prefs = ApplicationSettingsActivity.get(this);
		content = findViewById(R.id.content);
		findViewById(R.id.backButton).setOnClickListener(v -> finish());
		findViewById(R.id.quitButton).setOnClickListener(v -> finishAffinity());

		buildGeneral();
		buildAppearance();
		buildInput();
		buildStorage();
		buildDefaults();
		buildNetwork();
		buildPower();
		buildSecurity();
		buildExperimental();
		buildMisc();
	}

	// =========================================================================
	// Sections
	// =========================================================================

	private void buildGeneral()
	{
		section(R.string.cdb_adv_group_general);
		LinearLayout card = card();
		clientNameValue = valueRow(card, R.string.cdb_adv_client_name, R.string.cdb_adv_client_name_desc,
		                          ApplicationSettingsActivity.getClientName(this),
		                          v -> editClientName());
	}

	private void buildAppearance()
	{
		section(R.string.cdb_adv_group_appearance);
		LinearLayout card = card();

		themeValue = valueRow(card, R.string.cdb_adv_theme, R.string.cdb_adv_theme_desc,
		                     themeText(ApplicationSettingsActivity.getNightMode(this)), v -> pickTheme());
		fontScaleValue = valueRow(card, R.string.cdb_adv_font_scale,
		                          R.string.cdb_adv_font_scale_desc,
		                          fontScaleText(ApplicationSettingsActivity.getFontScale(this)),
		                          v -> pickFontScale());
		addSwitch(card, R.string.cdb_adv_hud, R.string.cdb_adv_hud_desc,
		          R.string.preference_key_ui_show_hud, true);
		addSwitch(card, R.string.cdb_adv_rounded, R.string.cdb_adv_rounded_desc,
		          R.string.preference_key_ui_fit_rounded_corners, false);
		addSwitch(card, R.string.cdb_adv_hide_status, R.string.cdb_adv_hide_status_desc,
		          R.string.preference_key_ui_hide_status_bar, false);
		addSwitch(card, R.string.cdb_adv_hide_nav, R.string.cdb_adv_hide_nav_desc,
		          R.string.preference_key_ui_hide_navigation_bar, false);
	}

	private void buildInput()
	{
		section(R.string.cdb_adv_group_input);
		LinearLayout card = card();

		addSwitch(card, R.string.cdb_adv_invert_scroll, R.string.cdb_adv_invert_scroll_desc,
		          R.string.preference_key_ui_invert_scrolling, true);
		addSwitch(card, R.string.cdb_adv_swap_mouse, 0,
		          R.string.preference_key_ui_swap_mouse_buttons, false);
		mouseSensitivityValue = valueRow(
		    card, R.string.cdb_adv_mouse_sensitivity, R.string.cdb_adv_mouse_sensitivity_desc,
		    sensitivityText(ApplicationSettingsActivity.getMouseSensitivity(this)),
		    v -> pickMouseSensitivity());
		doubleTapTimeValue = valueRow(
		    card, R.string.cdb_adv_double_tap_time, R.string.cdb_adv_double_tap_time_desc,
		    doubleTapTimeText(ApplicationSettingsActivity.getTouchDoubleTapTimeoutMs(this)),
		    v -> pickDoubleTapTime());
		doubleTapSlopValue = valueRow(
		    card, R.string.cdb_adv_double_tap_slop, R.string.cdb_adv_double_tap_slop_desc,
		    doubleTapSlopText(ApplicationSettingsActivity.getTouchDoubleTapSlopDp(this)),
		    v -> pickDoubleTapSlop());
		longPressValue = valueRow(
		    card, R.string.cdb_adv_long_press, R.string.cdb_adv_long_press_desc,
		    longPressText(ApplicationSettingsActivity.getLongPressTimeoutMs(this)),
		    v -> pickLongPress());
		dragStartValue = valueRow(
		    card, R.string.cdb_adv_drag_start, R.string.cdb_adv_drag_start_desc,
		    dragStartText(ApplicationSettingsActivity.getDragStartDp(this)),
		    v -> pickDragStart());
		addSwitch(card, R.string.cdb_adv_touch_autoscroll, R.string.cdb_adv_touch_autoscroll_desc,
		          R.string.preference_key_ui_auto_scroll_touchpointer, false);
		addSwitch(card, R.string.cdb_adv_back_altf4, R.string.cdb_adv_back_altf4_desc,
		          R.string.preference_key_ui_use_back_as_altf4, false);
		addSwitch(card, R.string.cdb_adv_phys_keyboard, R.string.cdb_adv_phys_keyboard_desc,
		          R.string.preference_key_ui_physical_keyboard_device_layout, false);
		actionRow(card, R.string.cdb_adv_keyboard_a11y, R.string.cdb_adv_keyboard_a11y_desc, v -> {
			try
			{
				startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
			}
			catch (Exception ignored)
			{
				Toast.makeText(this, R.string.cdb_coming_soon, Toast.LENGTH_SHORT).show();
			}
		});

		pointerValue = valueRow(card, R.string.cdb_adv_pointer_mode, R.string.cdb_adv_pointer_mode_desc,
		                        pointerText(ApplicationSettingsActivity.getDefaultPointerMode(this)),
		                        v -> pickPointerMode());
	}

	// -------------------------------------------------------------------------
	// 文件与存储：磁盘重定向
	//
	// Android 11 起分区存储由 FUSE 强制执行，libfreerdp 的 drive 通道用 open()
	// 读 /storage/emulated/0 同样会被拦，所以必须先拿到「所有文件访问」，
	// 开关才允许保持打开；否则远端只会出现一个读不了文件的空盘符。
	// -------------------------------------------------------------------------

	private void buildStorage()
	{
		section(R.string.cdb_adv_group_storage);
		LinearLayout card = card();

		final String key = getString(R.string.preference_key_ui_share_storage);
		LinearLayout row = row(card, getString(R.string.cdb_adv_share_storage),
		                       getString(R.string.cdb_adv_share_storage_desc));

		SwitchCompat toggle = new SwitchCompat(this);
		storageToggle = toggle;
		toggle.setChecked(prefs.getBoolean(key, false) &&
		                  ApplicationSettingsActivity.isShareStorageGranted());
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.leftMargin = dp(10);
		row.addView(toggle, lp);

		bindStorageToggle(toggle);
		clickable(row);
		row.setOnClickListener(v -> toggle.toggle());
	}

	private void bindStorageToggle(SwitchCompat toggle)
	{
		final String key = getString(R.string.preference_key_ui_share_storage);
		toggle.setOnCheckedChangeListener((button, checked) -> {
			if (!checked)
			{
				prefs.edit().putBoolean(key, false).apply();
				return;
			}
			if (ApplicationSettingsActivity.isShareStorageGranted())
			{
				prefs.edit().putBoolean(key, true).apply();
				return;
			}
			// 无权限先回弹，跳系统授权页，结果在 onResume 里补
			prefs.edit().putBoolean(key, false).apply();
			button.setChecked(false);
			requestStorageGrant();
		});
	}

	private void requestStorageGrant()
	{
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
			return;

		pendingStorageGrant = true;
		Toast.makeText(this, R.string.cdb_adv_share_storage_grant, Toast.LENGTH_LONG).show();
		try
		{
			startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
			                         Uri.parse("package:" + getPackageName())));
		}
		catch (Exception e)
		{
			// 个别 ROM 没有这个入口，退到应用详情页让用户手动打开
			try
			{
				startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
				                         Uri.parse("package:" + getPackageName())));
			}
			catch (Exception ignored)
			{
				pendingStorageGrant = false;
			}
		}
	}

	@Override protected void onResume()
	{
		super.onResume();
		if (!pendingStorageGrant || storageToggle == null)
			return;

		pendingStorageGrant = false;
		final String key = getString(R.string.preference_key_ui_share_storage);
		final boolean granted = ApplicationSettingsActivity.isShareStorageGranted();
		prefs.edit().putBoolean(key, granted).apply();
		storageToggle.setOnCheckedChangeListener(null);
		storageToggle.setChecked(granted);
		bindStorageToggle(storageToggle);
		if (!granted)
			Toast.makeText(this, R.string.cdb_adv_share_storage_denied, Toast.LENGTH_SHORT).show();
	}

	private void buildDefaults()
	{
		section(R.string.cdb_adv_group_defaults);
		LinearLayout card = card();

		resolutionValue =
		    valueRow(card, R.string.cdb_adv_default_resolution, 0,
		             resolutionText(ApplicationSettingsActivity.getDefaultResolution(this)),
		             v -> pickDefaultResolution());
		colorsValue =
		    valueRow(card, R.string.cdb_adv_default_colors, 0,
		             colorsText(ApplicationSettingsActivity.getDefaultColors(this)),
		             v -> pickDefaultColors());
		addSwitch(card, R.string.cdb_adv_default_h264, R.string.cdb_adv_default_h264_desc,
		          R.string.preference_key_default_h264, true);
	}

	private void buildNetwork()
	{
		section(R.string.cdb_adv_group_network);
		LinearLayout card = card();

		addSwitch(card, R.string.cdb_adv_udp, R.string.cdb_adv_udp_desc,
		          R.string.preference_key_experimental_udp, false);
	}

	private void buildPower()
	{
		section(R.string.cdb_adv_group_power);
		LinearLayout card = card();

		idleValue = valueRow(card, R.string.cdb_adv_idle, R.string.cdb_adv_idle_desc,
		                     idleText(ApplicationSettingsActivity.getDisconnectTimeout(this)),
		                     v -> editIdleTimeout());
		addSwitch(card, R.string.cdb_adv_keep_screen, 0,
		          R.string.preference_key_power_keep_screen_on_when_connected, false);
		addSwitch(card, R.string.cdb_adv_auto_reconnect, 0,
		          R.string.preference_key_power_auto_reconnect, true);
		addSwitch(card, R.string.cdb_pref_ask_exit, 0,
		          R.string.preference_key_ui_ask_on_exit,
		          ApplicationSettingsActivity.getAskOnExit(this));
	}

	private void buildSecurity()
	{
		section(R.string.cdb_adv_group_security);
		LinearLayout card = card();

		addSwitch(card, R.string.cdb_adv_accept_cert, R.string.cdb_adv_accept_cert_desc,
		          R.string.preference_key_accept_certificates, false);
		actionRow(card, R.string.cdb_adv_clear_cert, R.string.cdb_adv_clear_cert_desc,
		          v -> confirmClearCertificates());
	}

	private void buildExperimental()
	{
		section(R.string.cdb_adv_group_experimental);
		LinearLayout card = card();

		addSwitch(card, R.string.cdb_adv_remoteapp, R.string.cdb_adv_remoteapp_desc,
		          R.string.preference_key_experimental_remoteapp, false);
		addSwitch(card, R.string.cdb_adv_camera, R.string.cdb_adv_camera_desc,
		          R.string.preference_key_experimental_camera, false);
	}

	private void buildMisc()
	{
		section(R.string.cdb_adv_group_misc);
		LinearLayout card = card();

		actionRow(card, R.string.cdb_pref_help, 0,
		          v -> startActivity(new Intent(this, HelpActivity.class)));
		valueRow(card, R.string.cdb_pref_about, 0, appVersion(),
		         v -> startActivity(new Intent(this, AboutActivity.class)));

		TextView footer = new TextView(this);
		footer.setText(getString(R.string.cdb_version_fmt, appVersion()));
		footer.setTextSize(11);
		footer.setTextColor(col(R.color.cdb_text_3));
		footer.setLetterSpacing(0.08f);
		footer.setGravity(Gravity.CENTER);
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.topMargin = dp(22);
		content.addView(footer, lp);
	}

	private String appVersion()
	{
		try
		{
			PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
			return info.versionName != null ? info.versionName : "";
		}
		catch (PackageManager.NameNotFoundException e)
		{
			return "";
		}
	}

	// =========================================================================
	// Dialogs
	// =========================================================================

	private void editClientName()
	{
		EditText input = new EditText(this);
		input.setSingleLine(true);
		input.setInputType(InputType.TYPE_CLASS_TEXT);
		input.setText(ApplicationSettingsActivity.getClientName(this));
		input.setSelection(input.getText().length());

		FrameLayout box = new FrameLayout(this);
		int pad = dp(20);
		box.setPadding(pad, dp(8), pad, 0);
		box.addView(input, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
		                                               FrameLayout.LayoutParams.WRAP_CONTENT));

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_client_name_title)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    String value = input.getText().toString().trim();
			    if (value.isEmpty())
				    return;
			    prefs.edit()
			        .putString(getString(R.string.preference_key_client_name), value)
			        .apply();
			    clientNameValue.setText(value);
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private void editIdleTimeout()
	{
		EditText input = new EditText(this);
		input.setSingleLine(true);
		input.setInputType(InputType.TYPE_CLASS_NUMBER);
		int current = ApplicationSettingsActivity.getDisconnectTimeout(this);
		input.setText(String.valueOf(current));
		input.setSelection(input.getText().length());

		FrameLayout box = new FrameLayout(this);
		int pad = dp(20);
		box.setPadding(pad, dp(8), pad, 0);
		box.addView(input, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
		                                               FrameLayout.LayoutParams.WRAP_CONTENT));

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_idle_title)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = current;
			    try
			    {
				    value = Integer.parseInt(input.getText().toString().trim());
			    }
			    catch (NumberFormatException ignored)
			    {
			    }
			    value = Math.max(0, Math.min(30, value));
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_power_disconnect_timeout), value)
			        .apply();
			    idleValue.setText(idleText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private void confirmClearCertificates()
	{
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_clear_cert_title)
		    .setMessage(R.string.cdb_adv_clear_cert_msg)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> clearCertificates())
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private void clearCertificates()
	{
		File dir = new File(getFilesDir() + "/.freerdp");
		boolean ok = !dir.exists() || deleteDirectory(dir);
		Toast.makeText(this, ok ? R.string.cdb_adv_clear_done : R.string.cdb_adv_clear_failed,
		               Toast.LENGTH_SHORT)
		    .show();
	}

	private static boolean deleteDirectory(File dir)
	{
		if (dir.isDirectory())
		{
			File[] children = dir.listFiles();
			if (children != null)
			{
				for (File child : children)
				{
					if (!deleteDirectory(child))
						return false;
				}
			}
		}
		return dir.delete();
	}

	private CharSequence idleText(int minutes)
	{
		return minutes <= 0 ? getString(R.string.cdb_adv_idle_never)
		                    : getString(R.string.cdb_adv_idle_value, minutes);
	}

	private CharSequence themeText(int nightMode)
	{
		if (nightMode == androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
			return getString(R.string.cdb_adv_theme_dark);
		if (nightMode == androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
			return getString(R.string.cdb_adv_theme_light);
		return getString(R.string.cdb_adv_theme_auto);
	}

	private void pickTheme()
	{
		final String[] values = new String[] { "auto", "light", "dark" };
		final String[] labels =
		    new String[] { getString(R.string.cdb_adv_theme_auto), getString(R.string.cdb_adv_theme_light),
			               getString(R.string.cdb_adv_theme_dark) };
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_theme)
		    .setItems(labels, (d, which) -> {
			    prefs.edit().putString(getString(R.string.pref_key_theme), values[which]).apply();
			    themeValue.setText(themeText(ApplicationSettingsActivity.nightModeFor(values[which])));
			    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
			        ApplicationSettingsActivity.nightModeFor(values[which]));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence fontScaleText(float scale)
	{
		if (scale < 0.95f)
			return getString(R.string.cdb_adv_font_scale_small);
		if (scale < 1.1f)
			return getString(R.string.cdb_adv_font_scale_standard);
		if (scale < 1.25f)
			return getString(R.string.cdb_adv_font_scale_large);
		return getString(R.string.cdb_adv_font_scale_xlarge);
	}

	private void pickFontScale()
	{
		final String[] values = new String[] { "0.9", "1.0", "1.15", "1.3" };
		final String[] labels =
		    new String[] { getString(R.string.cdb_adv_font_scale_small),
			               getString(R.string.cdb_adv_font_scale_standard),
			               getString(R.string.cdb_adv_font_scale_large),
			               getString(R.string.cdb_adv_font_scale_xlarge) };
		final float current = ApplicationSettingsActivity.getFontScale(this);
		int checked = 1;
		float bestDiff = Float.MAX_VALUE;
		for (int i = 0; i < values.length; i++)
		{
			float diff = Math.abs(Float.parseFloat(values[i]) - current);
			if (diff < bestDiff)
			{
				bestDiff = diff;
				checked = i;
			}
		}
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_font_scale)
		    .setSingleChoiceItems(labels, checked, (d, which) -> {
			    prefs.edit()
			        .putString(getString(R.string.pref_key_font_scale), values[which])
			        .apply();
			    d.dismiss();
			    recreate();
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence pointerText(boolean pointer)
	{
		return getString(pointer ? R.string.cdb_adv_ptr_pointer : R.string.cdb_adv_ptr_touch);
	}

	private void pickPointerMode()
	{
		final boolean pointer = ApplicationSettingsActivity.getDefaultPointerMode(this);
		final String[] labels =
		    new String[] { getString(R.string.cdb_adv_ptr_touch), getString(R.string.cdb_adv_ptr_pointer) };
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_pointer_mode)
		    .setItems(labels, (d, which) -> {
			    prefs.edit()
			        .putString(getString(R.string.preference_key_ui_default_pointer_mode),
			                   which == 1 ? "pointer" : "touch")
			        .apply();
			    pointerValue.setText(pointerText(which == 1));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence sensitivityText(int percent)
	{
		return getString(R.string.cdb_adv_mouse_sensitivity_value, percent);
	}

	private void pickMouseSensitivity()
	{
		final int min = ApplicationSettingsActivity.MOUSE_SENSITIVITY_MIN;
		final int step = 10;
		final int steps = (ApplicationSettingsActivity.MOUSE_SENSITIVITY_MAX - min) / step;
		final int current = ApplicationSettingsActivity.getMouseSensitivity(this);

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		final int pad = dp(24);
		box.setPadding(pad, dp(8), pad, 0);

		final TextView label = new TextView(this);
		label.setText(sensitivityText(current));
		label.setTextSize(16);
		label.setTextColor(col(R.color.cdb_text));
		box.addView(label);

		final SeekBar bar = new SeekBar(this);
		bar.setMax(steps);
		bar.setKeyProgressIncrement(1);
		bar.setProgress((current - min) / step);
		LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		barLp.topMargin = dp(8);
		box.addView(bar, barLp);

		TextView tip = new TextView(this);
		tip.setText(R.string.cdb_adv_mouse_sensitivity_tip);
		tip.setTextSize(12);
		tip.setTextColor(col(R.color.cdb_text_3));
		LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		tipLp.topMargin = dp(4);
		box.addView(tip, tipLp);

		bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser)
			{
				label.setText(sensitivityText(min + progress * step));
			}

			@Override public void onStartTrackingTouch(SeekBar seekBar)
			{
			}

			@Override public void onStopTrackingTouch(SeekBar seekBar)
			{
			}
		});

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_mouse_sensitivity)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = min + bar.getProgress() * step;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_mouse_sensitivity), value)
			        .apply();
			    mouseSensitivityValue.setText(sensitivityText(value));
		    })
		    .setNeutralButton(R.string.cdb_adv_mouse_sensitivity_reset, (d, w) -> {
			    int value = ApplicationSettingsActivity.MOUSE_SENSITIVITY_DEFAULT;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_mouse_sensitivity), value)
			        .apply();
			    mouseSensitivityValue.setText(sensitivityText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence doubleTapTimeText(int ms)
	{
		return getString(R.string.cdb_adv_double_tap_time_value, ms);
	}

	private void pickDoubleTapTime()
	{
		final int min = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_TIMEOUT_MIN_MS;
		final int step = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_TIMEOUT_STEP_MS;
		final int steps =
		    (ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_TIMEOUT_MAX_MS - min) / step;
		final int current = ApplicationSettingsActivity.getTouchDoubleTapTimeoutMs(this);

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		final int pad = dp(24);
		box.setPadding(pad, dp(8), pad, 0);

		final TextView label = new TextView(this);
		label.setText(doubleTapTimeText(current));
		label.setTextSize(16);
		label.setTextColor(col(R.color.cdb_text));
		box.addView(label);

		final SeekBar bar = new SeekBar(this);
		bar.setMax(steps);
		bar.setKeyProgressIncrement(1);
		bar.setProgress((current - min) / step);
		LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		barLp.topMargin = dp(8);
		box.addView(bar, barLp);

		TextView tip = new TextView(this);
		tip.setText(R.string.cdb_adv_double_tap_time_tip);
		tip.setTextSize(12);
		tip.setTextColor(col(R.color.cdb_text_3));
		LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		tipLp.topMargin = dp(4);
		box.addView(tip, tipLp);

		bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser)
			{
				label.setText(doubleTapTimeText(min + progress * step));
			}

			@Override public void onStartTrackingTouch(SeekBar seekBar)
			{
			}

			@Override public void onStopTrackingTouch(SeekBar seekBar)
			{
			}
		});

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_double_tap_time)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = min + bar.getProgress() * step;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_touch_double_tap_ms), value)
			        .apply();
			    doubleTapTimeValue.setText(doubleTapTimeText(value));
		    })
		    .setNeutralButton(R.string.cdb_adv_mouse_sensitivity_reset, (d, w) -> {
			    int value = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_TIMEOUT_DEFAULT_MS;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_touch_double_tap_ms), value)
			        .apply();
			    doubleTapTimeValue.setText(doubleTapTimeText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence doubleTapSlopText(int dp)
	{
		if (dp <= 0)
			return getString(R.string.cdb_adv_double_tap_slop_off);
		return getString(R.string.cdb_adv_double_tap_slop_value, dp);
	}

	private void pickDoubleTapSlop()
	{
		final int min = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_SLOP_MIN_DP;
		final int step = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_SLOP_STEP_DP;
		final int steps =
		    (ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_SLOP_MAX_DP - min) / step;
		final int current = ApplicationSettingsActivity.getTouchDoubleTapSlopDp(this);

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		final int pad = dp(24);
		box.setPadding(pad, dp(8), pad, 0);

		final TextView label = new TextView(this);
		label.setText(doubleTapSlopText(current));
		label.setTextSize(16);
		label.setTextColor(col(R.color.cdb_text));
		box.addView(label);

		final SeekBar bar = new SeekBar(this);
		bar.setMax(steps);
		bar.setKeyProgressIncrement(1);
		bar.setProgress((current - min) / step);
		LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		barLp.topMargin = dp(8);
		box.addView(bar, barLp);

		TextView tip = new TextView(this);
		tip.setText(R.string.cdb_adv_double_tap_slop_tip);
		tip.setTextSize(12);
		tip.setTextColor(col(R.color.cdb_text_3));
		LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		tipLp.topMargin = dp(4);
		box.addView(tip, tipLp);

		bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser)
			{
				label.setText(doubleTapSlopText(min + progress * step));
			}

			@Override public void onStartTrackingTouch(SeekBar seekBar)
			{
			}

			@Override public void onStopTrackingTouch(SeekBar seekBar)
			{
			}
		});

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_double_tap_slop)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = min + bar.getProgress() * step;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_touch_double_tap_slop_dp), value)
			        .apply();
			    doubleTapSlopValue.setText(doubleTapSlopText(value));
		    })
		    .setNeutralButton(R.string.cdb_adv_mouse_sensitivity_reset, (d, w) -> {
			    int value = ApplicationSettingsActivity.TOUCH_DOUBLE_TAP_SLOP_DEFAULT_DP;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_touch_double_tap_slop_dp), value)
			        .apply();
			    doubleTapSlopValue.setText(doubleTapSlopText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence longPressText(int ms)
	{
		return getString(R.string.cdb_adv_long_press_value, ms);
	}

	private void pickLongPress()
	{
		final int min = ApplicationSettingsActivity.LONG_PRESS_TIMEOUT_MIN_MS;
		final int step = ApplicationSettingsActivity.LONG_PRESS_TIMEOUT_STEP_MS;
		final int steps =
		    (ApplicationSettingsActivity.LONG_PRESS_TIMEOUT_MAX_MS - min) / step;
		final int current = ApplicationSettingsActivity.getLongPressTimeoutMs(this);

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		final int pad = dp(24);
		box.setPadding(pad, dp(8), pad, 0);

		final TextView label = new TextView(this);
		label.setText(longPressText(current));
		label.setTextSize(16);
		label.setTextColor(col(R.color.cdb_text));
		box.addView(label);

		final SeekBar bar = new SeekBar(this);
		bar.setMax(steps);
		bar.setKeyProgressIncrement(1);
		bar.setProgress((current - min) / step);
		LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		barLp.topMargin = dp(8);
		box.addView(bar, barLp);

		TextView tip = new TextView(this);
		tip.setText(R.string.cdb_adv_long_press_tip);
		tip.setTextSize(12);
		tip.setTextColor(col(R.color.cdb_text_3));
		LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		tipLp.topMargin = dp(4);
		box.addView(tip, tipLp);

		bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser)
			{
				label.setText(longPressText(min + progress * step));
			}

			@Override public void onStartTrackingTouch(SeekBar seekBar)
			{
			}

			@Override public void onStopTrackingTouch(SeekBar seekBar)
			{
			}
		});

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_long_press)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = min + bar.getProgress() * step;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_long_press_ms), value)
			        .apply();
			    longPressValue.setText(longPressText(value));
		    })
		    .setNeutralButton(R.string.cdb_adv_mouse_sensitivity_reset, (d, w) -> {
			    int value = ApplicationSettingsActivity.LONG_PRESS_TIMEOUT_DEFAULT_MS;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_long_press_ms), value)
			        .apply();
			    longPressValue.setText(longPressText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence dragStartText(int dp)
	{
		return getString(R.string.cdb_adv_drag_start_value, dp);
	}

	private void pickDragStart()
	{
		final int min = ApplicationSettingsActivity.DRAG_START_MIN_DP;
		final int step = ApplicationSettingsActivity.DRAG_START_STEP_DP;
		final int steps = (ApplicationSettingsActivity.DRAG_START_MAX_DP - min) / step;
		final int current = ApplicationSettingsActivity.getDragStartDp(this);

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		final int pad = dp(24);
		box.setPadding(pad, dp(8), pad, 0);

		final TextView label = new TextView(this);
		label.setText(dragStartText(current));
		label.setTextSize(16);
		label.setTextColor(col(R.color.cdb_text));
		box.addView(label);

		final SeekBar bar = new SeekBar(this);
		bar.setMax(steps);
		bar.setKeyProgressIncrement(1);
		bar.setProgress((current - min) / step);
		LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		barLp.topMargin = dp(8);
		box.addView(bar, barLp);

		TextView tip = new TextView(this);
		tip.setText(R.string.cdb_adv_drag_start_tip);
		tip.setTextSize(12);
		tip.setTextColor(col(R.color.cdb_text_3));
		LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
		    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		tipLp.topMargin = dp(4);
		box.addView(tip, tipLp);

		bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser)
			{
				label.setText(dragStartText(min + progress * step));
			}

			@Override public void onStartTrackingTouch(SeekBar seekBar)
			{
			}

			@Override public void onStopTrackingTouch(SeekBar seekBar)
			{
			}
		});

		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_drag_start)
		    .setView(box)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    int value = min + bar.getProgress() * step;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_drag_start_dp), value)
			        .apply();
			    dragStartValue.setText(dragStartText(value));
		    })
		    .setNeutralButton(R.string.cdb_adv_mouse_sensitivity_reset, (d, w) -> {
			    int value = ApplicationSettingsActivity.DRAG_START_DEFAULT_DP;
			    prefs.edit()
			        .putInt(getString(R.string.preference_key_ui_drag_start_dp), value)
			        .apply();
			    dragStartValue.setText(dragStartText(value));
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence resolutionText(String value)
	{
		if ("fitscreen".equals(value))
			return getString(R.string.cdb_adv_res_fit);
		if ("automatic".equals(value))
			return getString(R.string.cdb_adv_res_auto);
		if (value.contains("x"))
			return value.replace('x', '\u00d7');
		return value;
	}

	private void pickDefaultResolution()
	{
		final String[] values =
		    new String[] { "automatic", "fitscreen", "1280x1024", "1920x1080", "1920x1200" };
		final CharSequence[] labels = new CharSequence[] { getString(R.string.cdb_adv_res_auto),
			                                               getString(R.string.cdb_adv_res_fit),
			                                               "1280\u00d71024", "1920\u00d71080",
			                                               "1920\u00d71200" };
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_default_resolution)
		    .setItems(labels, (d, which) -> {
			    prefs.edit()
			        .putString(getString(R.string.preference_key_default_resolution), values[which])
			        .apply();
			    resolutionValue.setText(labels[which]);
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private CharSequence colorsText(int colors)
	{
		if (colors == 16)
			return getString(R.string.cdb_adv_color_16);
		if (colors == 24)
			return getString(R.string.cdb_adv_color_24);
		return getString(R.string.cdb_adv_color_32);
	}

	private void pickDefaultColors()
	{
		final String[] values = new String[] { "32", "24", "16" };
		final CharSequence[] labels = new CharSequence[] { getString(R.string.cdb_adv_color_32),
			                                               getString(R.string.cdb_adv_color_24),
			                                               getString(R.string.cdb_adv_color_16) };
		new AlertDialog.Builder(this)
		    .setTitle(R.string.cdb_adv_default_colors)
		    .setItems(labels, (d, which) -> {
			    prefs.edit()
			        .putString(getString(R.string.preference_key_default_colors), values[which])
			        .apply();
			    colorsValue.setText(labels[which]);
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	// =========================================================================
	// Row builders
	// =========================================================================

	private void section(@StringRes int title)
	{
		LinearLayout header = new LinearLayout(this);
		header.setOrientation(LinearLayout.HORIZONTAL);
		header.setGravity(Gravity.CENTER_VERTICAL);

		View marker = new View(this);
		marker.setBackgroundResource(R.drawable.cdb_bg_section_marker);
		header.addView(marker, new LinearLayout.LayoutParams(dp(3), dp(12)));

		TextView view = new TextView(this);
		view.setText(title);
		view.setTextSize(12);
		view.setLetterSpacing(0.08f);
		view.setTypeface(Typeface.DEFAULT_BOLD);
		view.setTextColor(col(R.color.cdb_text_2));
		LinearLayout.LayoutParams textLp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		textLp.leftMargin = dp(8);
		header.addView(view, textLp);

		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.topMargin = dp(22);
		lp.bottomMargin = dp(9);
		lp.leftMargin = dp(4);
		content.addView(header, lp);
	}

	private LinearLayout card()
	{
		LinearLayout card = new LinearLayout(this);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundResource(R.drawable.cdb_bg_card);

		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		content.addView(card, lp);
		return card;
	}

	private LinearLayout row(LinearLayout card, CharSequence title, CharSequence summary)
	{
		if (card.getChildCount() > 0)
			divider(card);

		LinearLayout row = new LinearLayout(this);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setMinimumHeight(dp(56));
		row.setPadding(dp(16), dp(12), dp(16), dp(12));
		card.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                                LinearLayout.LayoutParams.WRAP_CONTENT));

		LinearLayout column = new LinearLayout(this);
		column.setOrientation(LinearLayout.VERTICAL);
		row.addView(column, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT,
		                                                  1f));

		TextView titleView = new TextView(this);
		titleView.setText(title);
		titleView.setTextSize(15);
		titleView.setTextColor(col(R.color.cdb_text));
		column.addView(titleView);

		if (summary != null && summary.length() > 0)
		{
			TextView summaryView = new TextView(this);
			summaryView.setText(summary);
			summaryView.setTextSize(12);
			summaryView.setTextColor(col(R.color.cdb_text_3));
			summaryView.setLineSpacing(dp(2), 1f);
			LinearLayout.LayoutParams lp =
			    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
			                                  LinearLayout.LayoutParams.WRAP_CONTENT);
			lp.topMargin = dp(4);
			column.addView(summaryView, lp);
		}

		return row;
	}

	private void addSwitch(LinearLayout card, @StringRes int title, @StringRes int summary,
	                       @StringRes int keyRes, boolean defaultValue)
	{
		String key = getString(keyRes);
		LinearLayout row = row(card, getString(title), summary == 0 ? null : getString(summary));

		SwitchCompat toggle = new SwitchCompat(this);
		toggle.setChecked(prefs.getBoolean(key, defaultValue));
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.leftMargin = dp(10);
		row.addView(toggle, lp);

		toggle.setOnCheckedChangeListener(
		    (button, checked) -> prefs.edit().putBoolean(key, checked).apply());

		clickable(row);
		row.setOnClickListener(v -> toggle.toggle());
	}

	private TextView valueRow(LinearLayout card, @StringRes int title, @StringRes int summary,
	                          CharSequence value, View.OnClickListener listener)
	{
		LinearLayout row = row(card, getString(title), summary == 0 ? null : getString(summary));

		TextView valueView = new TextView(this);
		valueView.setText(value);
		valueView.setTextSize(13);
		valueView.setTypeface(Typeface.DEFAULT_BOLD);
		valueView.setTextColor(col(R.color.cdb_primary));
		valueView.setSingleLine(true);
		valueView.setEllipsize(android.text.TextUtils.TruncateAt.END);
		valueView.setGravity(Gravity.END);
		// The value column gets the same share of the row as the title column so a long
		// value (e.g. client name at a larger font scale) cannot squeeze the title to one
		// character per line.
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
		lp.leftMargin = dp(10);
		row.addView(valueView, lp);

		row.addView(chevron());

		clickable(row);
		row.setOnClickListener(listener);
		return valueView;
	}

	private void actionRow(LinearLayout card, @StringRes int title, @StringRes int summary,
	                       View.OnClickListener listener)
	{
		LinearLayout row = row(card, getString(title), summary == 0 ? null : getString(summary));
		row.addView(chevron());

		clickable(row);
		row.setOnClickListener(listener);
	}

	private ImageView chevron()
	{
		ImageView view = new ImageView(this);
		view.setImageResource(R.drawable.cdb_ic_chevron_right);
		view.setColorFilter(col(R.color.cdb_chevron));
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(18), dp(18));
		lp.leftMargin = dp(6);
		view.setLayoutParams(lp);
		return view;
	}

	private void divider(LinearLayout card)
	{
		View view = new View(this);
		view.setBackgroundColor(col(R.color.cdb_divider));
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                  Math.max(1, dp(0.5f)));
		lp.leftMargin = dp(16);
		lp.rightMargin = dp(16);
		card.addView(view, lp);
	}

	private void clickable(View view)
	{
		TypedValue value = new TypedValue();
		getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
		view.setBackgroundResource(value.resourceId);
		view.setClickable(true);
	}

	private int col(int id)
	{
		return ContextCompat.getColor(this, id);
	}

	private int dp(float value)
	{
		return Math.round(value * getResources().getDisplayMetrics().density);
	}
}
