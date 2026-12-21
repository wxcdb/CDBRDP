/*
   Application Settings Activity

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceManager;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.freerdp.freerdpcore.R;

import java.io.File;
import java.util.UUID;

public class ApplicationSettingsActivity
    extends CdbBaseActivity implements PreferenceFragmentCompat.OnPreferenceStartFragmentCallback
{
	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		setContentView(R.layout.activity_settings);

		// Ensure app setting defaults are initialised and the client name is set.
		get(this);

		if (getSupportActionBar() != null)
		{
			getSupportActionBar().setDisplayHomeAsUpEnabled(true);
		}

		if (savedInstanceState == null)
		{
			getSupportFragmentManager()
			    .beginTransaction()
			    .replace(R.id.settings_fragment_container, new MainFragment())
			    .commit();
		}
	}

	@Override public boolean onSupportNavigateUp()
	{
		if (getSupportFragmentManager().getBackStackEntryCount() > 0)
		{
			getSupportFragmentManager().popBackStack();
		}
		else
		{
			finish();
		}
		return true;
	}

	@Override
	public boolean onPreferenceStartFragment(PreferenceFragmentCompat caller, Preference pref)
	{
		PreferenceFragmentCompat fragment =
		    (PreferenceFragmentCompat)getSupportFragmentManager().getFragmentFactory().instantiate(
		        getClassLoader(), pref.getFragment());
		fragment.setArguments(pref.getExtras());

		getSupportFragmentManager()
		    .beginTransaction()
		    .replace(R.id.settings_fragment_container, fragment)
		    .addToBackStack(null)
		    .commit();
		return true;
	}

	// =========================================================================
	// Inner PreferenceFragmentCompat classes — one per settings category.
	// The app:fragment attribute in settings_app_headers.xml references these
	// using the $ notation, e.g. "...ApplicationSettingsActivity$ClientFragment".
	// =========================================================================

	/** Root screen listing all settings categories. */
	public static class MainFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_headers, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class ClientFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_client, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class AppearanceFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_appearance, rootKey);
			ListPreference theme = findPreference(getString(R.string.pref_key_theme));
			if (theme != null)
				theme.setOnPreferenceChangeListener((p, v) -> {
					// AppCompatDelegate recreates started activities itself when the night mode changes;
					// an extra recreate() here would relaunch twice.
					AppCompatDelegate.setDefaultNightMode(nightModeFor((String)v));
					return true;
				});
			ListPreference fontScale = findPreference(getString(R.string.pref_key_font_scale));
			if (fontScale != null)
				fontScale.setOnPreferenceChangeListener((p, v) -> {
					if (p.getKey() != null && v instanceof String)
					{
						// Persist before posting recreate so the new Activity reads the new scale.
						getPreferenceManager().getSharedPreferences()
						    .edit()
						    .putString(p.getKey(), (String)v)
						    .apply();
					}
					final androidx.fragment.app.FragmentActivity activity = requireActivity();
					View decor = activity.getWindow().getDecorView();
					decor.post(() -> {
						if (!activity.isFinishing() && !activity.isDestroyed())
							activity.recreate();
					});
					return true;
				});
		}
	}

	// -------------------------------------------------------------------------

	public static class InputFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_input, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class NetworkFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_network, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class DefaultsFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_defaults, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class PowerFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_power, rootKey);
		}
	}

	// -------------------------------------------------------------------------

	public static class SecurityFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_security, rootKey);

			Preference clearCache =
			    findPreference(getString(R.string.preference_key_security_clear_certificate_cache));
			if (clearCache != null)
				clearCache.setOnPreferenceClickListener(pref -> {
					showClearCacheDialog();
					return true;
				});
		}

		private void showClearCacheDialog()
		{
			new AlertDialog
			    .Builder(requireContext()) // TODO: DialogFragment with ViewModel to survive config
			                               // changes
			    .setTitle(R.string.dlg_title_clear_cert_cache)
			    .setMessage(R.string.dlg_msg_clear_cert_cache)
			    .setPositiveButton(android.R.string.ok,
			                       (d, w) -> {
				                       clearCertificateCache();
				                       d.dismiss();
			                       })
			    .setNegativeButton(android.R.string.cancel, (d, w) -> d.dismiss())
			    .setIcon(android.R.drawable.ic_delete)
			    .show();
		}

		private boolean deleteDirectory(File dir)
		{
			if (dir.isDirectory())
			{
				String[] children = dir.list();
				if (children == null)
					return false;
				for (String file : children)
				{
					if (!deleteDirectory(new File(dir, file)))
						return false;
				}
			}
			return dir.delete();
		}

		private void clearCertificateCache()
		{
			Context context = requireContext();
			File dir = new File(context.getFilesDir() + "/.freerdp");
			if (dir.exists())
			{
				if (deleteDirectory(dir))
					Toast.makeText(context, R.string.info_reset_success, Toast.LENGTH_LONG).show();
				else
					Toast.makeText(context, R.string.info_reset_failed, Toast.LENGTH_LONG).show();
			}
			else
			{
				Toast.makeText(context, R.string.info_reset_success, Toast.LENGTH_LONG).show();
			}
		}
	}

	public static class ExperimentalFragment extends CdbPreferenceFragment
	{
		@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey)
		{
			setPreferencesFromResource(R.xml.settings_app_experimental, rootKey);
		}
	}

	// Preference key convention: "experimental.<feature>".
	public static boolean isExperimentalEnabled(Context context, String feature)
	{
		return get(context).getBoolean("experimental." + feature, false);
	}

	// get() 会被鼠标/滚轮事件、HUD、会话初始化反复调用（每秒可达上百次）。
	// SharedPreferences 实例与 key 字符串在整个进程内不会变，缓存起来，
	// 省掉每次都跑 8 遍 setDefaultValues + getString。
	private static volatile SharedPreferences cachedPreferences;
	private static volatile String cachedClientNameKey;

	public static SharedPreferences get(Context context)
	{
		SharedPreferences preferences = cachedPreferences;
		if (preferences == null)
		{
			Context appContext = context.getApplicationContext();
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_client, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_power, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_security, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_appearance, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_input, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_network, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_defaults, false);
			PreferenceManager.setDefaultValues(appContext, R.xml.settings_app_experimental, false);
			preferences = PreferenceManager.getDefaultSharedPreferences(appContext);
			cachedPreferences = preferences;
		}

		String key = cachedClientNameKey;
		if (key == null)
		{
			key = context.getString(R.string.preference_key_client_name);
			cachedClientNameKey = key;
		}
		final String value = preferences.getString(key, "");
		if (value == null || value.isEmpty())
		{
			final String android_id = UUID.randomUUID().toString();
			final String defaultValue = context.getString(R.string.preference_default_client_name);
			final String name = defaultValue + "-" + android_id;
			preferences.edit().putString(key, name.substring(0, 31)).apply();
		}

		return preferences;
	}

	public static int getDisconnectTimeout(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getInt(
		    context.getString(R.string.preference_key_power_disconnect_timeout), 0);
	}

	public static boolean getKeepScreenOnWhenConnected(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_power_keep_screen_on_when_connected), false);
	}

	public static boolean getAutoReconnect(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_power_auto_reconnect), true);
	}

	public static boolean getHideStatusBar(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(context.getString(R.string.preference_key_ui_hide_status_bar),
		                              false);
	}

	public static boolean getHideNavigationBar(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_hide_navigation_bar), false);
	}

	public static boolean getFitRoundedCorners(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_fit_rounded_corners), false);
	}

	public static boolean getUseBackAsAltf4(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_use_back_as_altf4), false);
	}

	public static boolean getPhysicalKeyboardDeviceLayout(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_physical_keyboard_device_layout), false);
	}

	public static boolean getAcceptAllCertificates(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_accept_certificates), false);
	}

	public static boolean getSwapMouseButtons(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_swap_mouse_buttons), false);
	}

	// 鼠标灵敏度（触控板模式）：百分比，40% ~ 240%，默认 120%（经实测最顺手）。
	public static final int MOUSE_SENSITIVITY_MIN = 40;
	public static final int MOUSE_SENSITIVITY_MAX = 240;
	public static final int MOUSE_SENSITIVITY_DEFAULT = 120;

	public static int getMouseSensitivity(Context context)
	{
		final int value = get(context).getInt(
		    context.getString(R.string.preference_key_ui_mouse_sensitivity),
		    MOUSE_SENSITIVITY_DEFAULT);
		return Math.max(MOUSE_SENSITIVITY_MIN, Math.min(MOUSE_SENSITIVITY_MAX, value));
	}

	public static float getMouseSensitivityScale(Context context)
	{
		return getMouseSensitivity(context) / 100f;
	}

	// 触摸模式双击容错：两次轻点的时间间隔与落点范围。
	public static final int TOUCH_DOUBLE_TAP_TIMEOUT_MIN_MS = 100;
	public static final int TOUCH_DOUBLE_TAP_TIMEOUT_MAX_MS = 500;
	public static final int TOUCH_DOUBLE_TAP_TIMEOUT_STEP_MS = 50;
	public static final int TOUCH_DOUBLE_TAP_TIMEOUT_DEFAULT_MS = 350;
	public static final int TOUCH_DOUBLE_TAP_SLOP_MIN_DP = 0;
	public static final int TOUCH_DOUBLE_TAP_SLOP_MAX_DP = 80;
	public static final int TOUCH_DOUBLE_TAP_SLOP_STEP_DP = 4;
	public static final int TOUCH_DOUBLE_TAP_SLOP_DEFAULT_DP = 36;

	public static int getTouchDoubleTapTimeoutMs(Context context)
	{
		final int value = get(context).getInt(
		    context.getString(R.string.preference_key_ui_touch_double_tap_ms),
		    TOUCH_DOUBLE_TAP_TIMEOUT_DEFAULT_MS);
		return Math.max(TOUCH_DOUBLE_TAP_TIMEOUT_MIN_MS,
		                Math.min(TOUCH_DOUBLE_TAP_TIMEOUT_MAX_MS, value));
	}

	public static int getTouchDoubleTapSlopDp(Context context)
	{
		final int value = get(context).getInt(
		    context.getString(R.string.preference_key_ui_touch_double_tap_slop_dp),
		    TOUCH_DOUBLE_TAP_SLOP_DEFAULT_DP);
		return Math.max(TOUCH_DOUBLE_TAP_SLOP_MIN_DP,
		                Math.min(TOUCH_DOUBLE_TAP_SLOP_MAX_DP, value));
	}

	// 拖动模拟：长按触发时间与长按后的拖动启动距离（触摸 / 触控板模式共用）。
	public static final int LONG_PRESS_TIMEOUT_MIN_MS = 200;
	public static final int LONG_PRESS_TIMEOUT_MAX_MS = 800;
	public static final int LONG_PRESS_TIMEOUT_STEP_MS = 50;
	public static final int LONG_PRESS_TIMEOUT_DEFAULT_MS = 300;
	public static final int DRAG_START_MIN_DP = 8;
	public static final int DRAG_START_MAX_DP = 64;
	public static final int DRAG_START_STEP_DP = 4;
	public static final int DRAG_START_DEFAULT_DP = 16;

	public static int getLongPressTimeoutMs(Context context)
	{
		final int value = get(context).getInt(
		    context.getString(R.string.preference_key_ui_long_press_ms),
		    LONG_PRESS_TIMEOUT_DEFAULT_MS);
		return Math.max(LONG_PRESS_TIMEOUT_MIN_MS,
		                Math.min(LONG_PRESS_TIMEOUT_MAX_MS, value));
	}

	public static int getDragStartDp(Context context)
	{
		final int value = get(context).getInt(
		    context.getString(R.string.preference_key_ui_drag_start_dp),
		    DRAG_START_DEFAULT_DP);
		return Math.max(DRAG_START_MIN_DP, Math.min(DRAG_START_MAX_DP, value));
	}

	/**
	 * 是否把手机存储映射成远程电脑上的 sdcard 磁盘。
	 *
	 * 这里只反映用户意图；是否真的能读到文件由 {@code isShareStorageGranted} 决定，
	 * 两者都为真时 LibFreeRDP 才会追加 /drive 参数。
	 */
	public static boolean getShareStorage(Context context)
	{
		return get(context).getBoolean(
		    context.getString(R.string.preference_key_ui_share_storage), false);
	}

	/**
	 * Android 11 起分区存储由 FUSE 强制执行，native 代码同样受管，
	 * 因此必须拿到「所有文件访问」才能让 drive 通道读写 /storage/emulated/0。
	 */
	public static boolean isShareStorageGranted()
	{
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
			return Environment.isExternalStorageManager();
		return true;
	}

	public static boolean getInvertScrolling(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_invert_scrolling), true);
	}

	public static boolean getAskOnExit(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(context.getString(R.string.preference_key_ui_ask_on_exit),
		                              true);
	}

	public static boolean getAutoScrollTouchPointer(Context context)
	{
		SharedPreferences preferences = get(context);
		return preferences.getBoolean(
		    context.getString(R.string.preference_key_ui_auto_scroll_touchpointer), false);
	}

	public static String getClientName(Context context)
	{
		SharedPreferences preferences = get(context);
		String name = preferences.getString(context.getString(R.string.preference_key_client_name), "");
		return name != null ? name : "";
	}

	/** 会话左上角的网络 / 画质浮层是否显示。 */
	public static boolean getShowHud(Context context)
	{
		return get(context).getBoolean(context.getString(R.string.preference_key_ui_show_hud), true);
	}

	/** 进入会话时的默认输入方式：true = 触控板（光标），false = 触摸。 */
	public static boolean getDefaultPointerMode(Context context)
	{
		return "pointer".equals(get(context).getString(
		    context.getString(R.string.preference_key_ui_default_pointer_mode), "touch"));
	}

	public static String getDefaultResolution(Context context)
	{
		String value = get(context).getString(
		    context.getString(R.string.preference_key_default_resolution), "automatic");
		return value != null ? value : "automatic";
	}

	public static int getDefaultColors(Context context)
	{
		try
		{
			return Integer.parseInt(get(context).getString(
			    context.getString(R.string.preference_key_default_colors), "32"));
		}
		catch (NumberFormatException e)
		{
			return 32;
		}
	}

	public static boolean getDefaultH264(Context context)
	{
		return get(context).getBoolean(context.getString(R.string.preference_key_default_h264), true);
	}

	/** 把「新建设备默认值」套到刚创建的书签上；已存在的设备不会被改动。 */
	public static void applyDefaults(Context context, com.freerdp.freerdpcore.domain.BookmarkBase bookmark)
	{
		if (bookmark == null)
			return;

		com.freerdp.freerdpcore.domain.BookmarkBase.ScreenSettings screen =
		    bookmark.getActiveScreenSettings();
		screen.setResolution(getDefaultResolution(context), 0, 0);
		screen.setColors(getDefaultColors(context));

		com.freerdp.freerdpcore.domain.BookmarkBase.PerformanceFlags perf =
		    bookmark.getActivePerformanceFlags();
		perf.setH264(getDefaultH264(context));
	}

	public static int getNightMode(Context context)
	{
		return nightModeFor(
		    get(context).getString(context.getString(R.string.pref_key_theme), "dark"));
	}

	/** 应用界面字号缩放比例；默认 1.0（标准）。 */
	public static float getFontScale(Context context)
	{
		String value = PreferenceManager.getDefaultSharedPreferences(context)
		                   .getString(context.getString(R.string.pref_key_font_scale), "1.0");
		try
		{
			float scale = Float.parseFloat(value);
			if (scale < 0.8f)
				return 0.8f;
			if (scale > 1.4f)
				return 1.4f;
			return scale;
		}
		catch (Exception e)
		{
			return 1.0f;
		}
	}

	public static int nightModeFor(String value)
	{
		if (value == null)
			return AppCompatDelegate.MODE_NIGHT_YES;
		switch (value)
		{
			case "light":
				return AppCompatDelegate.MODE_NIGHT_NO;
			case "dark":
				return AppCompatDelegate.MODE_NIGHT_YES;
			default:
				return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
		}
	}
}
