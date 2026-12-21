/*
   Android Session Activity

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz
   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
 */

package com.freerdp.freerdpcore.presentation;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Bitmap.Config;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;

import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver.OnGlobalLayoutListener;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Toast;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.application.GlobalApp;
import com.freerdp.freerdpcore.application.SessionState;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.services.LibFreeRDP;
import com.freerdp.freerdpcore.utils.ClipboardManagerProxy;
import com.freerdp.freerdpcore.utils.SessionCoverStore;

public class SessionActivity extends CdbBaseActivity
    implements LibFreeRDP.UIEventListener, ClipboardManagerProxy.OnClipboardChangedListener
{
	public static final String PARAM_CONNECTION_REFERENCE = "conRef";
	public static final String PARAM_INSTANCE = "instance";
	private static final String PARAM_RECONNECT_TOKEN = "reconnect_token";
	private static final String TAG = "FreeRDP.SessionActivity";
	static volatile SessionActivity activeSession;
	private volatile Bitmap bitmap;
	private volatile SessionState session;
	private volatile SessionView sessionView;
	private volatile boolean destroyed = false;
	private TouchPointerView touchPointerView;

	private static final int REFRESH_SESSIONVIEW = 1;
	private static final int DISPLAY_TOAST = 2;
	private static final int GRAPHICS_CHANGED = 6;
	private static final int POINTER_SET = 7;
	private static final int REQUEST_MEDIA_PERMISSIONS = 100;

	private RailWindowManager railManager;
	private SessionNetworkHud networkHud;

	private final Handler uiHandler = new Handler(Looper.getMainLooper()) {
		@Override public void handleMessage(Message msg)
		{
			switch (msg.what)
			{
				case GRAPHICS_CHANGED:
				{
					if (destroyed)
						break;
					if (sessionView != null)
						sessionView.onSurfaceChange(session);
					if (scrollView != null)
						scrollView.requestLayout();
					break;
				}
				case REFRESH_SESSIONVIEW:
				{
					if (!destroyed && sessionView != null)
						sessionView.invalidateRegion();
					break;
				}
				case DISPLAY_TOAST:
				{
					if (destroyed || msg.obj == null)
						break;
					Toast errorToast = Toast.makeText(getApplicationContext(), msg.obj.toString(),
					                                  Toast.LENGTH_LONG);
					errorToast.show();
					break;
				}
				case POINTER_SET:
				{
					if (destroyed)
						break;
					Bundle data = msg.getData();
					if (data != null && data.containsKey("pixels"))
					{
						int[] pixels = data.getIntArray("pixels");
						int width = data.getInt("width");
						int height = data.getInt("height");
						int hotX = data.getInt("hotX");
						int hotY = data.getInt("hotY");
						if (sessionView != null)
							sessionView.setRemoteCursor(pixels, width, height, hotX, hotY);
						if (touchPointerView != null)
							touchPointerView.setRemoteCursor(pixels, width, height, hotX, hotY);
					}
					else
					{
						if (sessionView != null)
							sessionView.setRemoteCursor(null, 0, 0, 0, 0);
						if (touchPointerView != null)
							touchPointerView.setRemoteCursor(null, 0, 0, 0, 0);
					}
					break;
				}
			}
		}
	};

	private int screen_width;
	private int screen_height;

	private BookmarkBase pendingConnectBookmark = null;
	private boolean connectCancelledByUser = false;
	private boolean sessionRunning = false;
	private long backPressedTime = 0;

	/** 自动重连时把书签交给下一个 Activity 实例（同一进程内的静态交接，带一次性 token）。 */
	private static BookmarkBase reconnectBookmark = null;
	private static long reconnectToken = 0;
	private static long nextReconnectToken = 0;
	/** 正在为“需要重连才生效”的设置做自动重连，断开回调里不再退出会话。 */
	private boolean autoReconnecting = false;

	private SessionViewModel sessionViewModel;
	private ScrollView2D scrollView;
	private ClipboardManagerProxy mClipboardManager;
	private SessionInputManager inputManager;
	private SessionDialogs dialogs;

	private SessionGripHandle gripHandle;
	private SessionControlPanel controlPanel;
	private boolean keepScreenOn = false;

	// 连接成功后自动截一帧远程画面作为首页 / 设备详情页封面
	private volatile boolean sessionReady = false;
	private long coverBookmarkId = 0;
	private int coverCaptureAttempts = 0;
	private final Runnable coverCaptureRunnable = new Runnable() {
		@Override public void run()
		{
			if (destroyed || !sessionReady || coverBookmarkId <= 0)
				return;
			Bitmap surface = bitmap;
			if (surface != null && !surface.isRecycled() &&
			    SessionCoverStore.isUsableFrame(surface))
			{
				Bitmap copy = null;
				try
				{
					copy = surface.copy(Bitmap.Config.RGB_565, false);
				}
				catch (OutOfMemoryError | RuntimeException e)
				{
					Log.w(TAG, "Failed to copy session cover frame", e);
				}
				if (copy != null)
				{
					SessionCoverStore.saveAsync(getApplicationContext(), coverBookmarkId, copy);
					Log.v(TAG, "Session cover captured for bookmark " + coverBookmarkId);
					return;
				}
			}
			// 桌面还没画出来（纯黑/纯白）时隔一会儿再试几次
			if (++coverCaptureAttempts < 6)
				uiHandler.postDelayed(this, 1500);
		}
	};

	private void scheduleCoverCapture()
	{
		if (destroyed || session == null)
			return;
		BookmarkBase bookmark = session.getBookmark();
		if (bookmark == null || bookmark.getType() != BookmarkBase.TYPE_MANUAL ||
		    bookmark.getId() <= 0)
			return;
		coverBookmarkId = bookmark.getId();
		coverCaptureAttempts = 0;
		uiHandler.removeCallbacks(coverCaptureRunnable);
		uiHandler.postDelayed(coverCaptureRunnable, 1800);
	}

	// 可视区高度变化（键盘占掉底部）时的滚动补偿状态
	private int lastUsableHeight = -1;
	private int scrollBeforeShrink = -1;
	private int shrinkScrollY = -1;

	void hideSystemBars()
	{
		if (destroyed || isDestroyed())
			return;
		boolean hideStatusBar = ApplicationSettingsActivity.getHideStatusBar(this);
		boolean hideNavBar = ApplicationSettingsActivity.getHideNavigationBar(this);

		if (inputManager != null && inputManager.isSoftInputActive())
		{
			// out of immersive mode while the IME is up, so the back gesture works right away
			hideNavBar = false;
		}

		WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

		if (getSupportActionBar() != null)
			getSupportActionBar().hide();

		WindowInsetsControllerCompat controller =
		    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
		controller.setAppearanceLightStatusBars(false);
		controller.setAppearanceLightNavigationBars(false);

		getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
		getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
			getWindow().setNavigationBarContrastEnforced(false);

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
		{
			int toHide = 0;
			int toShow = 0;
			if (hideStatusBar)
				toHide |= WindowInsetsCompat.Type.statusBars();
			else
				toShow |= WindowInsetsCompat.Type.statusBars();

			if (hideNavBar)
				toHide |= WindowInsetsCompat.Type.navigationBars();
			else
				toShow |= WindowInsetsCompat.Type.navigationBars();

			if (toHide != 0)
			{
				// whatever stays hidden keeps immersive behaviour; BEHAVIOR_DEFAULT would let any
				// tap on the session pull the bar back in
				controller.setSystemBarsBehavior(
				    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
				controller.hide(toHide);
			}

			if (toShow != 0)
			{
				controller.show(toShow);
			}
		}
		else
		{
			// API 29: layout flags must be set explicitly to keep drawing behind system bars.
			int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
			            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
			if (hideStatusBar)
				flags |= View.SYSTEM_UI_FLAG_FULLSCREEN;
			if (hideNavBar)
				flags |= View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
			if ((flags & (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)) !=
			    0)
				flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

			getWindow().getDecorView().setSystemUiVisibility(flags);
		}

		WindowManager.LayoutParams lp = getWindow().getAttributes();
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
			lp.layoutInDisplayCutoutMode =
			    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
		else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
			lp.layoutInDisplayCutoutMode =
			    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		getWindow().setAttributes(lp);
	}

	@Override public void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);

		hideSystemBars();

		this.setContentView(R.layout.session);

		// 左上角 HUD：延迟 / 协议 / 分辨率 / 码率。session 在连接回调里才赋值，
		// 这里用 provider 延迟取值，避免初始化顺序耦合。
		networkHud = new SessionNetworkHud(this, () -> session != null ? session.getInstance() : 0);
		networkHud.setEnabled(ApplicationSettingsActivity.getShowHud(this));

		Log.v(TAG, "Session.onCreate");

		// ATTENTION: We use the onGlobalLayout notification to start our
		// session.
		// This is because only then we can know the exact size of our session
		// when using fit screen
		// accounting for any status bars etc. that Android might throws on us.
		// A bit weird looking
		// but this is the only way ...
		final View activityRootView = findViewById(R.id.session_root_view);
		activityRootView.setFitsSystemWindows(false);
		ViewCompat.setOnApplyWindowInsetsListener(activityRootView,
		                                          (v, insets) -> onWindowInsetsChanged(v, insets));
		activityRootView.getViewTreeObserver().addOnGlobalLayoutListener(
		    new OnGlobalLayoutListener() {
			    @Override public void onGlobalLayout()
			    {
				    if (destroyed)
				    {
					    activityRootView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
					    return;
				    }
				    if (sessionRunning)
					    return;
				    screen_width = scrollView.getWidth() - scrollView.getPaddingLeft() -
				                   scrollView.getPaddingRight();
				    screen_height = scrollView.getHeight() - scrollView.getPaddingTop() -
				                    scrollView.getPaddingBottom();
				    if (screen_width <= 0 || screen_height <= 0)
					    return;

				    // start session once the real content size is known
				    sessionRunning = true;
				    activityRootView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
				    processIntent(getIntent());
			    }
		    });

		sessionView = findViewById(R.id.sessionView);
		sessionView.requestFocus();

		touchPointerView = findViewById(R.id.touchPointerView);

		gripHandle = new SessionGripHandle(this, () -> {
			// 拉手兼任面板把手：面板开着就收起，关着就打开
			if (controlPanel != null && controlPanel.isShowing())
				controlPanel.hide();
			else
				showControlPanel();
		});

		controlPanel = new SessionControlPanel(this, new SessionControlPanel.Listener() {
			@Override public void onRequestExit()
			{
				requestDisconnect();
			}

			@Override public void onToggleKeyboard()
			{
				if (inputManager != null)
					inputManager.toggleKeyboard();
			}

			@Override public void onResetZoom()
			{
				resetZoom();
			}

			@Override public float onQueryZoom()
			{
				return sessionView != null ? sessionView.getZoom() : 1.0f;
			}

			@Override public void onPointerModeChanged(boolean pointerMode)
			{
				// 触控 / 触控板两种手指模式只由用户选择决定，物理鼠标接入不改变它
				if (inputManager != null)
					inputManager.setTouchPointerActive(pointerMode);
			}

			@Override public void onKeepScreenChanged(boolean keep)
			{
				setKeepScreenOnFlag(keep);
			}

			@Override public void onRotateScreen()
			{
				rotateScreen();
			}

			@Override public void onPanelVisibilityChanged(boolean visible)
			{
				if (gripHandle == null)
					return;

				// 面板打开时隐藏拉手（面板上不留把手）；关闭后拉手回到屏幕边缘
				if (visible)
					gripHandle.dockToPanel();
				else
					gripHandle.undock();
			}

			@Override public void onResolutionPicked(String preset)
			{
				applyResolutionPreset(preset);
			}

			@Override public void onDesktopScalePicked(int percent)
			{
				applyDesktopScale(percent);
			}

			@Override public void onH264Changed(boolean on)
			{
				if (session == null || session.getBookmark() == null)
					return;
				session.getBookmark().getActivePerformanceFlags().setH264(on);
				persistBookmark();
				restartSession();
			}

			@Override public void onSoundChanged(boolean on)
			{
				if (session == null || session.getBookmark() == null)
					return;
				// /audio-mode：0 = 在设备播放，1 = 在服务器播放，2 = 不播放
				session.getBookmark().getAdvancedSettings().setRedirectSound(on ? 0 : 2);
				persistBookmark();
				restartSession();
			}

			@Override public void onUdpChanged(boolean on)
			{
				ApplicationSettingsActivity.get(SessionActivity.this)
				    .edit()
				    .putBoolean(getString(R.string.preference_key_experimental_udp), on)
				    .apply();
				restartSession();
			}

			@Override public void onHudChanged(boolean on)
			{
				ApplicationSettingsActivity.get(SessionActivity.this)
				    .edit()
				    .putBoolean(getString(R.string.preference_key_ui_show_hud), on)
				    .apply();
				if (networkHud != null)
					networkHud.setEnabled(on);
			}
		});

		ExtendedKeyboardView keyboard = findViewById(R.id.extended_keyboard);

		scrollView = findViewById(R.id.sessionScrollView);
		scrollView.setScrollViewListener(null);
		// 键盘（系统输入法或扩展键盘）占掉底部时，可视区高度变小，但画面仍停在顶部，
		// 输入框就被挡在键盘后面了。这里盯着可视区高度变化来补偿滚动。
		scrollView.getViewTreeObserver().addOnGlobalLayoutListener(this::onViewportChanged);
		railManager = new RailWindowManager(this, findViewById(R.id.railContainer), sessionView);
		sessionViewModel = new ViewModelProvider(this).get(SessionViewModel.class);
		sessionViewModel.getState().observe(this, this::onConnectionStateChanged);

		dialogs = new SessionDialogs(this, new SessionDialogs.OnUserCancelListener() {
			@Override public void onUserCancel()
			{
				connectCancelledByUser = true;
			}
		});

		// Wire up the input manager (instance is attached later in bindSession()).
		inputManager =
		    new SessionInputManager(this, scrollView, sessionView, touchPointerView, keyboard);
		sessionView.setSessionViewListener(inputManager);
		touchPointerView.setTouchPointerListener(inputManager);
		sessionView.setScaleGestureDetector(
		    new ScaleGestureDetector(this, inputManager.getPinchZoomListener()));

		// 进入会话就按全局默认值决定用触摸还是触控板；物理鼠标接入不会自动改这个选择
		inputManager.setTouchPointerActive(ApplicationSettingsActivity.getDefaultPointerMode(this));

		mClipboardManager = ClipboardManagerProxy.getClipboardManager(this);
		mClipboardManager.addClipboardChangedListener(this);

		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override public void handleOnBackPressed()
			{
				handleBackPressed();
			}
		});

		hideSystemBars();
	}

	@Override public void onWindowFocusChanged(boolean hasFocus)
	{
		super.onWindowFocusChanged(hasFocus);
		if (!hasFocus)
		{
			// 按住鼠标键时被弹窗 / 通知栏抢走焦点，收不到抬起事件；先补发抬起，
			// 免得远端一直按着左键（表现为拖动停不下来、点什么都变成框选）。
			if (sessionView != null)
			{
				sessionView.releaseMouseCapture();
				sessionView.releaseMouseButtons();
			}
			return;
		}
		if (destroyed)
			return;
		hideSystemBars();
		if (isClipboardEnabled() && mClipboardManager != null)
			mClipboardManager.getPrimaryClipManually();
	}

	@Override protected void onStart()
	{
		super.onStart();
		Log.v(TAG, "Session.onStart");
		if (session != null)
			LibFreeRDP.setForeground(session.getInstance(), true);
	}

	@Override protected void onRestart()
	{
		super.onRestart();
		Log.v(TAG, "Session.onRestart");
	}

	@Override protected void onResume()
	{
		super.onResume();
		Log.v(TAG, "Session.onResume");
		activeSession = this;
		if (networkHud != null)
			networkHud.start();
	}

	@Override protected void onPause()
	{
		super.onPause();
		Log.v(TAG, "Session.onPause");
		if (networkHud != null)
			networkHud.stop();
		if (sessionView != null)
		{
			sessionView.releaseMouseCapture();
			sessionView.releaseMouseButtons();
		}
		if (activeSession == this)
			activeSession = null;
		// hide any visible keyboards and leave no stale key/mouse state in the remote session
		if (inputManager != null)
		{
			inputManager.hideKeyboards();
			inputManager.cancelPendingEvents();
		}
	}

	@Override protected void onStop()
	{
		super.onStop();
		Log.v(TAG, "Session.onStop");
		if (session != null)
			LibFreeRDP.setForeground(session.getInstance(), false);
	}

	@Override protected void onDestroy()
	{
		destroyed = true;
		Log.v(TAG, "Session.onDestroy");

		// Wake any background connect thread blocked in a dialog before touching native state.
		if (dialogs != null)
			dialogs.cancelPending();
		if (connectThread != null)
			connectThread.interrupt();
		if (inputManager != null)
			inputManager.detachSession();
		if (networkHud != null)
			networkHud.release();
		if (railManager != null)
			railManager.release();
		if (controlPanel != null)
			controlPanel.release();
		uiHandler.removeCallbacksAndMessages(null);

		if (sessionViewModel != null)
			sessionViewModel.unregister();
		if (mClipboardManager != null)
			mClipboardManager.removeClipboardboardChangedListener(this);

		final SessionState previous = session;
		session = null;
		if (previous != null)
		{
			previous.setUIEventListener(null);
			LibFreeRDP.disconnect(previous.getInstance());
			GlobalApp.freeSession(previous.getInstance());
		}
		if (GlobalApp.getSessions().isEmpty())
			GlobalApp.cancelDisconnectTimer();

		super.onDestroy();
	}

	@Override public void onConfigurationChanged(Configuration newConfig)
	{
		super.onConfigurationChanged(newConfig);
		if (destroyed)
			return;

		hideSystemBars();

		// 面板与拉手的贴边方式跟着姿态走：横屏贴右侧，竖屏贴底部
		if (gripHandle != null)
			gripHandle.applyOrientationLayout();
		if (controlPanel != null)
			controlPanel.applyOrientationLayout();

		syncRemoteResolutionAfterRotate();
	}

	/**
	 * 旋屏后把新的视口尺寸重新协商给远端。
	 *
	 * 之前的实现是在 onConfigurationChanged 里直接发 sendMonitorLayout，
	 * 但那一刻 scrollView 还没按新方向重新布局，发出去的仍是旋转前的尺寸，
	 * 等于什么也没做。结果是手机竖过来了，远端桌面还按横屏尺寸绘制，
	 * 客户端把这张横图按宽度缩小，就成了“顶上一窄条、下面一片黑”。
	 *
	 * 这里等布局落定后再读真实宽高，并且把“自动”与“适应屏幕”两种会话
	 * 都算进来；固定分辨率的书签保持原样，用户明确选过尺寸就不该被改。
	 */
	private void syncRemoteResolutionAfterRotate()
	{
		if (session == null || scrollView == null)
			return;

		scrollView.getViewTreeObserver().addOnGlobalLayoutListener(
		    new OnGlobalLayoutListener() {
			    @Override public void onGlobalLayout()
			    {
				    scrollView.getViewTreeObserver().removeOnGlobalLayoutListener(this);

				    if (destroyed || session == null || session.getBookmark() == null)
					    return;

				    int w = scrollView.getWidth() - scrollView.getPaddingLeft() -
				            scrollView.getPaddingRight();
				    int h = scrollView.getHeight() - scrollView.getPaddingTop() -
				            scrollView.getPaddingBottom();
				    if (w <= 0 || h <= 0)
					    return;

				    screen_width = w;
				    screen_height = h;

				    BookmarkBase.ScreenSettings settings =
				        session.getBookmark().getActiveScreenSettings();
				    if (!settings.isAutomatic() && !settings.isFitScreen())
					    return;

				    settings.setWidth(w);
				    settings.setHeight(h);
				    LibFreeRDP.sendMonitorLayout(session.getInstance(), w, h);

				    // 远端会按新尺寸重建 surface，先把手动缩放清零，避免叠加
				    if (sessionView != null)
					    sessionView.setZoom(1.0f);
			    }
		    });
	}

	private WindowInsetsCompat onWindowInsetsChanged(View rootView, WindowInsetsCompat windowInsets)
	{
		boolean fitSafeArea = ApplicationSettingsActivity.getFitRoundedCorners(this);
		boolean hideStatusBar = ApplicationSettingsActivity.getHideStatusBar(this);
		boolean hideNavBar = ApplicationSettingsActivity.getHideNavigationBar(this);

		int insetsTop = windowInsets
		                    .getInsets(WindowInsetsCompat.Type.statusBars() |
		                               WindowInsetsCompat.Type.displayCutout())
		                    .top;
		rootView.setPadding(0, hideStatusBar ? 0 : insetsTop, 0, 0);
		Insets navInsets = hideNavBar
		                       ? Insets.NONE
		                       : windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars());
		if (gripHandle != null)
			gripHandle.setInsets(navInsets.left, hideStatusBar ? 0 : insetsTop,
			                     navInsets.right, navInsets.bottom);
		if (networkHud != null)
			networkHud.setInsets(
			    windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout()).left, 0);

		int safeLeft = 0, safeTop = 0, safeRight = 0, safeBottom = 0;
		if (fitSafeArea && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
		{
			WindowInsets platformInsets = windowInsets.toWindowInsets();
			if (platformInsets != null)
			{
				boolean landscape = getResources().getConfiguration().orientation ==
				                    Configuration.ORIENTATION_LANDSCAPE;

				int radTL = cornerRadius(platformInsets, RoundedCorner.POSITION_TOP_LEFT);
				int radBL = cornerRadius(platformInsets, RoundedCorner.POSITION_BOTTOM_LEFT);
				int radTR = cornerRadius(platformInsets, RoundedCorner.POSITION_TOP_RIGHT);
				int radBR = cornerRadius(platformInsets, RoundedCorner.POSITION_BOTTOM_RIGHT);

				if (landscape)
				{
					safeLeft = Math.max(0, Math.max(radTL, radBL) - rootView.getPaddingLeft());
					safeRight = Math.max(0, Math.max(radTR, radBR) - rootView.getPaddingRight());
				}
				else
				{
					safeTop = Math.max(0, Math.max(radTL, radTR) - rootView.getPaddingTop());
					safeBottom = Math.max(0, Math.max(radBL, radBR) - rootView.getPaddingBottom());
				}
			}
		}

		int imeBottom = windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom;

		// the only reliable account of whether the IME is really on screen: it lets the input
		// manager tell an external dismissal from a show request that has not animated in yet
		if (inputManager != null)
			inputManager.onImeVisibilityChanged(imeBottom > 0);

		View extKeyboard = findViewById(R.id.extended_keyboard);
		if (extKeyboard instanceof ExtendedKeyboardView)
		{
			// imeBottom already covers the nav bar, so don't pad for it twice
			int kbdBottom = imeBottom > 0 ? 0 : navInsets.bottom;
			((ExtendedKeyboardView)extKeyboard)
			    .setInsets(Math.max(navInsets.left, safeLeft), Math.max(navInsets.right, safeRight),
			               kbdBottom);
		}

		// the keyboard reserves the bottom inset through its own margin, so the scroll view
		// above it must not pad for the nav bar again
		boolean kbdVisible = extKeyboard != null && extKeyboard.getVisibility() == View.VISIBLE;
		int scrollBottom;
		if (kbdVisible)
			scrollBottom = 0;
		else if (imeBottom > 0)
			// 系统输入法：targetSdk 35+ 强制 edge-to-edge 后 adjustResize 不再缩窗口，
			// 底部必须自己让出来，否则下半屏一直压在键盘底下
			scrollBottom = imeBottom;
		else
			scrollBottom = Math.max(safeBottom, navInsets.bottom);
		scrollView.setPadding(Math.max(safeLeft, navInsets.left), safeTop,
		                      Math.max(safeRight, navInsets.right), scrollBottom);

		// insets are consumed here, so lift the extended keyboard above the IME
		if (extKeyboard != null)
		{
			ViewGroup.MarginLayoutParams lp =
			    (ViewGroup.MarginLayoutParams)extKeyboard.getLayoutParams();
			if (lp.bottomMargin != imeBottom)
			{
				lp.bottomMargin = imeBottom;
				extKeyboard.setLayoutParams(lp);
			}
		}

		return WindowInsetsCompat.CONSUMED;
	}

	/**
	 * 可视区变矮时把画面往上顶：键盘占掉底部之后，画面仍停在顶部，
	 * 刚才点的输入框就落到可视区外面了。
	 *
	 * <p>触发条件是「可视区高度变化」而不是「输入法高度变化」——底部空间有两种来源：
	 * 扩展键盘（布局高度缩，scrollView 的 layout_above）和系统输入法（scrollView 的
	 * 底部 padding）。两者都会让可用高度变小，这里统一按高度差补偿。
	 *
	 * <p>滚动目标是「最近一次按下鼠标键的远端落点」落在可视区中部——物理鼠标、触控板、
	 * 触屏轻点都会在输入管理器下发 DOWN 时记下（SessionInputManager.sendCursor）；没有点击
	 * 记录时退回当前远端光标位置，再退回旧的单指落点；都没有才沿用“贴底”旧逻辑。
	 * 之前只看手指 ACTION_DOWN：用鼠标点远程输入框时没有这个点，于是走“贴底”把画面
	 * 底端（任务栏）顶到键盘上沿，刚点的中上部输入位置反而被滚出屏幕。
	 * 空间恢复时若用户没自己滚过，回到原位。
	 */
	private void onViewportChanged()
	{
		if (destroyed || scrollView == null || sessionView == null)
			return;

		final int usableH =
		    scrollView.getHeight() - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
		if (usableH <= 0)
			return;

		if (lastUsableHeight < 0)
		{
			lastUsableHeight = usableH;
			return;
		}
		if (usableH == lastUsableHeight)
			return;

		final int prevUsableH = lastUsableHeight;
		final int prevScroll = scrollView.getScrollY();
		final boolean shrank = usableH < prevUsableH;
		lastUsableHeight = usableH;

		final int contentH = scrollView.getChildCount() > 0
		                         ? scrollView.getChildAt(0).getHeight() -
		                               sessionView.getTouchPointerPaddingHeight()
		                         : 0;
		final int maxScroll = Math.max(0, contentH - usableH);
		if (maxScroll <= 0)
		{
			// 全部内容都进得了可视区，不需要滚
			if (shrank)
				scrollView.scrollTo(scrollView.getScrollX(), 0);
			return;
		}

		if (shrank)
		{
			if (scrollBeforeShrink < 0)
				scrollBeforeShrink = prevScroll;

			// 优先用最近一次按钮按下的地点（物理鼠标 / 触控板 / 触屏点击都记），
			// 其次当前远端光标位置，最后才用旧的单指落点
			float focusY = sessionView.getLastClickViewY();
			if (focusY < 0f)
				focusY = sessionView.getPointerViewY();
			if (focusY < 0f)
				focusY = sessionView.getLastTapY();
			final int contentTop =
			    sessionView.getParent() instanceof View ? ((View)sessionView.getParent()).getTop() : 0;
			final int target;
			if (focusY >= 0f)
				target = Math.round(contentTop + focusY - scrollView.getPaddingTop() -
				                    usableH * 0.5f);
			else
				// 完全没有落点：把原本贴底的内容继续顶到键盘上沿
				target = prevScroll + (prevUsableH - usableH);
			shrinkScrollY = Math.max(0, Math.min(target, maxScroll));
			scrollView.scrollTo(scrollView.getScrollX(), shrinkScrollY);
		}
		else if (scrollBeforeShrink >= 0)
		{
			// 只有在键盘弹出期间没被手动滚过（差值 ≤2px）才回到原位
			if (shrinkScrollY >= 0 && Math.abs(prevScroll - shrinkScrollY) <= 2)
				scrollView.scrollTo(scrollView.getScrollX(),
				                    Math.min(scrollBeforeShrink, maxScroll));
			scrollBeforeShrink = -1;
			shrinkScrollY = -1;
		}
	}

	@RequiresApi(Build.VERSION_CODES.S)
	private static int cornerRadius(WindowInsets insets, int position)
	{
		RoundedCorner corner = insets.getRoundedCorner(position);
		return (corner != null) ? corner.getRadius() : 0;
	}

	private void processIntent(Intent intent)
	{
		if (destroyed || intent == null)
		{
			closeSessionActivity(RESULT_CANCELED);
			return;
		}

		// 自动重连：上一个 Activity 把要连的书签直接交过来，用它即可——
		// 内存里就是刚改过的设置，不用等数据库回写完成。
		// 必须校验一次性 token，避免系统重建 Activity 时误消费过期交接。
		BookmarkBase reconnect = null;
		final long token = intent.getLongExtra(PARAM_RECONNECT_TOKEN, 0);
		if (token != 0)
		{
			synchronized (SessionActivity.class)
			{
				if (reconnectBookmark != null && token == reconnectToken)
				{
					reconnect = reconnectBookmark;
					reconnectBookmark = null;
					reconnectToken = 0;
				}
			}
		}
		if (reconnect != null)
		{
			connect(reconnect);
			return;
		}

		// get either session instance or create one from a bookmark/uri
		Bundle bundle = intent.getExtras();
		Uri openUri = intent.getData();
		if (openUri != null)
		{
			// Launched from URI, e.g:
			// freerdp://user@ip:port/connect?sound=&rfx=&p=password&clipboard=%2b&themes=-
			connect(openUri);
		}
		else if (bundle != null && bundle.containsKey(PARAM_INSTANCE))
		{
			int inst = bundle.getInt(PARAM_INSTANCE, 0);
			session = GlobalApp.getSession(inst);
			// 进程被回收后系统可能用旧 intent 恢复 Activity，此时实例已不存在，
			// 直接关掉比在 getSurface() 上崩掉更合理。
			if (session == null || session.getSurface() == null ||
			    session.getSurface().getBitmap() == null)
			{
				closeSessionActivity(RESULT_CANCELED);
				return;
			}
			bitmap = session.getSurface().getBitmap();
			sessionRunning = true;
			bindSession();
		}
		else if (bundle != null && bundle.containsKey(PARAM_CONNECTION_REFERENCE))
		{
			String refStr = bundle.getString(PARAM_CONNECTION_REFERENCE);
			if (ConnectionReference.isHostnameReference(refStr))
			{
				final String target = ConnectionReference.getHostname(refStr);
				final String host = ConnectionReference.getHostWithoutPort(target);
				if (host.isEmpty())
				{
					closeSessionActivity(RESULT_CANCELED);
					return;
				}
				BookmarkBase bookmark = new BookmarkBase();
				bookmark.setHostname(host);
				bookmark.setPort(ConnectionReference.getPortFromAddress(target, 3389));
				if (bookmark.getLabel().trim().isEmpty())
					bookmark.setLabel(target);
				connect(bookmark);
			}
			else if (ConnectionReference.isBookmarkReference(refStr))
			{
				sessionViewModel.loadBookmarkById(
				    ConnectionReference.getBookmarkId(refStr), bookmark -> {
					    if (destroyed || isFinishing())
						    return;
					    if (bookmark != null)
						    connect(bookmark);
					    else
						    closeSessionActivity(RESULT_CANCELED);
				    });
			}
			else
			{
				closeSessionActivity(RESULT_CANCELED);
			}
		}
		else
		{
			// no session found - exit
			closeSessionActivity(RESULT_CANCELED);
		}
	}

	private void connect(BookmarkBase bookmark)
	{
		if (destroyed || isFinishing() || bookmark == null)
		{
			closeSessionActivity(RESULT_CANCELED);
			return;
		}
		if (screen_width <= 0 || screen_height <= 0)
		{
			android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
			if (screen_width <= 0)
				screen_width = metrics.widthPixels;
			if (screen_height <= 0)
				screen_height = metrics.heightPixels;
		}
		session = GlobalApp.createSession(bookmark, getApplicationContext());
		if (session == null || session.getInstance() == 0)
		{
			session = null;
			closeSessionActivity(RESULT_CANCELED);
			return;
		}

		BookmarkBase.ScreenSettings screenSettings =
		    session.getBookmark().getActiveScreenSettings();
		Log.v(TAG, "Screen Resolution: " + screenSettings.getResolutionString());
		if (screenSettings.isAutomatic() || screenSettings.isFitScreen())
		{
			// 自动模式和“适应屏幕”都直接映射到设备实际尺寸
			screenSettings.setHeight(screen_height);
			screenSettings.setWidth(screen_width);
		}

		// RECORD_AUDIO / CAMERA: only if the matching redirect is enabled.

		java.util.ArrayList<String> needed = new java.util.ArrayList<>();
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN)
		{
			final String permission = Manifest.permission.ACCESS_LOCAL_NETWORK;

			if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
				needed.add(permission);
		}

		if (bookmark.getAdvancedSettings().getRedirectMicrophone() &&
		    checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
		        PackageManager.PERMISSION_GRANTED)
			needed.add(Manifest.permission.RECORD_AUDIO);
		if (bookmark.getAdvancedSettings().getRedirectCamera() &&
		    checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
			needed.add(Manifest.permission.CAMERA);

		if (!needed.isEmpty())
		{
			pendingConnectBookmark = bookmark;
			requestPermissions(needed.toArray(new String[0]), REQUEST_MEDIA_PERMISSIONS);
			return;
		}

		connectWithTitle(bookmark.getLabel());
	}

	@Override
	public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
	                                       @NonNull int[] grantResults)
	{
		super.onRequestPermissionsResult(requestCode, permissions, grantResults);
		if (requestCode != REQUEST_MEDIA_PERMISSIONS)
			return;
		if (destroyed || isFinishing())
			return;
		BookmarkBase bookmark = pendingConnectBookmark;
		pendingConnectBookmark = null;
		if (bookmark == null || session == null)
			return;
		connectWithTitle(bookmark.getLabel());
	}

	private void connect(Uri openUri)
	{
		if (destroyed || isFinishing())
		{
			closeSessionActivity(RESULT_CANCELED);
			return;
		}
		session = GlobalApp.createSession(openUri, getApplicationContext());
		if (session == null || session.getInstance() == 0)
		{
			session = null;
			closeSessionActivity(RESULT_CANCELED);
			return;
		}
		String title = openUri.getAuthority();
		if (title == null || title.trim().isEmpty())
			title = openUri.toString();
		connectWithTitle(title);
	}

	static class ConnectThread extends Thread
	{
		private final SessionState runnableSession;
		private final Context context;

		public ConnectThread(@NonNull Context context, @NonNull SessionState session)
		{
			this.context = context;
			runnableSession = session;
		}

		public void run()
		{
			try
			{
				runnableSession.connect(context.getApplicationContext());
			}
			catch (RuntimeException e)
			{
				Log.e(TAG, "Connection thread failed", e);
				GlobalApp.notifyConnectionFailure(runnableSession.getInstance());
			}
		}
	}

	private ConnectThread connectThread = null;

	private void connectWithTitle(String title)
	{
		if (destroyed || isFinishing() || session == null || session.getInstance() == 0)
			return;
		final long instance = session.getInstance();
		sessionReady = false;
		uiHandler.removeCallbacks(coverCaptureRunnable);
		coverBookmarkId = 0;
		coverCaptureAttempts = 0;
		session.setUIEventListener(this);

		sessionViewModel.register(instance);

		dialogs.showProgress(title, () -> {
			connectCancelledByUser = true;
			LibFreeRDP.cancelConnection(instance);
		});

		connectThread = new ConnectThread(getApplicationContext(), session);
		connectThread.start();
	}

	// binds the current session to the activity by wiring it up with the
	// sessionView and updating all internal objects accordingly
	private void bindSession()
	{
		if (destroyed || session == null || sessionView == null)
			return;
		Log.v(TAG, "bindSession called");
		session.setUIEventListener(this);
		sessionView.onSurfaceChange(session);
		scrollView.requestLayout();

		Bitmap surface = session.getSurface() != null ? session.getSurface().getBitmap() : null;
		if (surface != null)
			bitmap = surface;
		inputManager.attachSession(session.getInstance(), bitmap);
		inputManager.setScreenSize(screen_width, screen_height);
		hideSystemBars();
		View rootView = findViewById(R.id.session_root_view);
		if (rootView != null)
			ViewCompat.requestApplyInsets(rootView);
	}

	public void showControlPanel()
	{
		if (controlPanel == null)
			return;
		boolean pointer = inputManager != null && inputManager.isTouchPointerActive();
		controlPanel.setPointerMode(pointer, false);
		controlPanel.setKeepScreen(keepScreenOn);
		fillPanelState();
		controlPanel.show();
	}

	/** 打开面板前把当前分辨率 / 画质 / 声音 / UDP / HUD 状态填进去。 */
	private void fillPanelState()
	{
		if (controlPanel == null)
			return;

		BookmarkBase bookmark = session != null ? session.getBookmark() : null;
		if (bookmark == null)
		{
			// 通过 URI 直连的会话没有书签，显示当前协商到的分辨率
			controlPanel.setResolutionSelection(screen_width + "×" + screen_height, 0);
		}
		else
		{
			BookmarkBase.ScreenSettings screen = bookmark.getActiveScreenSettings();
			int index = 0;
			String res = screen.getResolutionString();
			if ("automatic".equals(res))
			{
				res = getString(R.string.resolution_automatic);
				index = 0;
			}
			else if ("fitscreen".equals(res))
			{
				res = getString(R.string.resolution_fit);
				index = 1;
			}
			else if ("custom".equals(res))
			{
				res = screen.getWidth() + "×" + screen.getHeight();
				index = 0;
			}
			else
			{
				index = resolutionPresetIndex(res);
			}
			controlPanel.setResolutionSelection(res, index);
			controlPanel.setDesktopScale(screen.getScaleDesktop());
			controlPanel.setH264(bookmark.getActivePerformanceFlags().getH264());
			// /audio-mode 0 = 在设备播放；1 = 服务器播放、2 = 不播放都算“关”
			controlPanel.setSound(bookmark.getAdvancedSettings().getRedirectSound() == 0);
		}

		controlPanel.setUdp(ApplicationSettingsActivity.isExperimentalEnabled(this, "udp_transport"));
		controlPanel.setHud(ApplicationSettingsActivity.getShowHud(this));
		controlPanel.setScreenSize(screen_width, screen_height);

		long inst = session != null ? session.getInstance() : 0;
		long[] stats = inst != 0 ? LibFreeRDP.getNetworkStats(inst) : null;
		if (stats == null)
			controlPanel.setNetworkStatus(getString(R.string.cdb_hud_connecting), 0xFF8E8E93);
		else
		{
			long rtt = stats[1];
			int color = rtt <= 0 ? 0xFFFF9F0A : (rtt < 60 ? 0xFF34C759 : (rtt < 150 ? 0xFFFF9F0A : 0xFFFF453A));
			String proto = stats[0] == 2 ? getString(R.string.cdb_hud_udp)
			                             : (stats[0] == 1 ? getString(R.string.cdb_hud_udp_pending)
			                                              : getString(R.string.cdb_hud_tcp));
			String text = rtt > 0 ? getString(R.string.cdb_hud_network,
			                                  getString(rtt < 60 ? R.string.cdb_hud_net_good
			                                                    : (rtt < 150 ? R.string.cdb_hud_net_ok
			                                                                 : R.string.cdb_hud_net_bad)),
			                                  rtt)
			                      : getString(R.string.cdb_hud_net_unknown);
			controlPanel.setNetworkStatus(text + " · " + proto, color);
		}
	}

	/** 面板里分辨率预设在列表中的下标（与 RESOLUTION_VALUES 顺序一致）。 */
	private int resolutionPresetIndex(String preset)
	{
		if ("1280x1024".equalsIgnoreCase(preset))
			return 2;
		if ("1920x1080".equalsIgnoreCase(preset))
			return 3;
		if ("1920x1200".equalsIgnoreCase(preset))
			return 4;
		return 0;
	}

	/** 桌面缩放是连接参数，改完只落库，重连后由 /scale-desktop 生效。 */
	private void applyDesktopScale(int percent)
	{
		if (session == null || session.getBookmark() == null)
			return;
		BookmarkBase.ScreenSettings screen = session.getBookmark().getActiveScreenSettings();
		screen.setScale(percent == 100 ? "100" : "custom", percent, screen.getScaleDevice());
		persistBookmark();
		restartSession();
	}

	/**
	 * 声音 / H.264 / 桌面缩放 / UDP 都是连接参数，只能重连生效。
	 * 与其弹一句“请重新连接”让用户自己退出再进，不如直接重启会话：
	 * 断开当前实例，然后把同一个书签对象交给新建的 Activity 接着连。
	 */
	private void restartSession()
	{
		if (destroyed || session == null || session.getInstance() == 0)
			return;
		if (autoReconnecting)
			return;

		BookmarkBase bookmark = session.getBookmark();
		if (bookmark == null)
			return;

		synchronized (SessionActivity.class)
		{
			reconnectBookmark = bookmark;
			reconnectToken = ++nextReconnectToken;
		}
		autoReconnecting = true;
		if (controlPanel != null && controlPanel.isShowing())
			controlPanel.hide();
		toast(R.string.cdb_reconnecting);
		LibFreeRDP.disconnect(session.getInstance());
	}

	/** 分辨率：改设备设置并立刻让远端重排（需要服务端支持 RDPEDISP）。 */
	private void applyResolutionPreset(String preset)
	{
		if (session == null || session.getInstance() == 0 || session.getBookmark() == null)
			return;
		if (preset == null)
			return;
		BookmarkBase.ScreenSettings settings = session.getBookmark().getActiveScreenSettings();
		settings.setResolution(preset, 0, 0);
		persistBookmark();

		int w, h;
		if ("fitscreen".equals(preset))
		{
			w = screen_width;
			h = screen_height;
		}
		else if (preset.contains("x"))
		{
			try
			{
				String[] parts = preset.split("x");
				w = Integer.parseInt(parts[0].trim());
				h = Integer.parseInt(parts[1].trim());
			}
			catch (RuntimeException e)
			{
				w = screen_width;
				h = screen_height;
			}
		}
		else
		{
			w = screen_width;
			h = screen_height;
		}
		if (w <= 0 || h <= 0)
			return;
		LibFreeRDP.sendMonitorLayout(session.getInstance(), w, h);
		if (networkHud != null)
			networkHud.setDisplay(w, h, 0);
		toast(getString(R.string.cdb_resolution_applied, w, h));
	}

	/** 保存当前书签（手动书签才会写库）。 */
	private void persistBookmark()
	{
		if (session == null || session.getBookmark() == null)
			return;
		if (session.getBookmark().getType() != BookmarkBase.TYPE_MANUAL)
			return;
		if (sessionViewModel != null)
			sessionViewModel.updateBookmark(session.getBookmark());
	}

	private void toast(int resId)
	{
		toast(getString(resId));
	}

	private void toast(String text)
	{
		android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show();
	}

	public void togglePointerMode()
	{
		if (inputManager == null)
			return;
		boolean pointer = !inputManager.isTouchPointerActive();
		inputManager.setTouchPointerActive(pointer);
		if (controlPanel != null && controlPanel.isShowing())
			controlPanel.setPointerMode(pointer, false);
	}

	/**
	 * 画面缩放在「100% 原始大小」和「适应屏幕」之间切换，按钮文案跟着变。
	 *
	 * <p>100% 是默认状态（一个远程像素对一个屏幕像素），此时整屏放不下桌面，点一下缩到
	 * 整屏可见；再点回来。缩小状态下重置必须同时归零滚动，否则画面会停在放大时的右下角。
	 */
	public void resetZoom()
	{
		if (sessionView == null)
			return;

		if (Math.abs(sessionView.getZoom() - 1.0f) < 0.01f)
		{
			final float fit = computeFitZoom();
			if (fit >= 0.999f)
			{
				// 视口本来就比桌面大，没有可缩的余量
				toast(R.string.cdb_zoom_fit_already);
				return;
			}
			sessionView.setZoom(fit);
			if (scrollView != null)
				scrollView.scrollTo(0, 0);
			toast(getString(R.string.cdb_zoom_fit_done, Math.round(fit * 100)));
			return;
		}

		sessionView.setZoom(1.0f);
		if (scrollView != null)
			scrollView.scrollTo(0, 0);
		toast(R.string.cdb_zoom_reset_done);
	}

	/** 整个远程桌面刚好铺满可视区时的缩放比例；没有有效尺寸时退回 100%。 */
	private float computeFitZoom()
	{
		if (sessionView == null || scrollView == null)
			return 1.0f;

		final int remoteW = sessionView.getRemoteWidth();
		final int remoteH = sessionView.getRemoteHeight();
		if (remoteW <= 0 || remoteH <= 0)
			return 1.0f;

		final int usableW =
		    scrollView.getWidth() - scrollView.getPaddingLeft() - scrollView.getPaddingRight();
		final int usableH =
		    scrollView.getHeight() - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
		if (usableW <= 0 || usableH <= 0)
			return 1.0f;

		final float scale = Math.min((float)usableW / remoteW, (float)usableH / remoteH);
		return Math.max(SessionView.MIN_SCALE_FACTOR,
		                Math.min(scale, SessionView.MAX_SCALE_FACTOR));
	}

	public void setKeepScreenOnFlag(boolean keep)
	{
		keepScreenOn = keep;
		if (keep)
			getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		else
			getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
	}

	/**
	 * 真的把画面转到另一个方向：横屏 <-> 竖屏。
	 *
	 * 会话默认由清单里的 sensorLandscape 强制成横屏；这里按点击瞬间的实际方向取反，
	 * 所以连续点会来回切。两侧都用 SENSOR_*，转过之后还能翻转手机让画面跟着翻，
	 * 不会卡死在一个朝向；也刻意不用 SCREEN_ORIENTATION_LOCKED，那是“别动”。
	 */
	public void rotateScreen()
	{
		boolean landscape = getResources().getConfiguration().orientation ==
		                    Configuration.ORIENTATION_LANDSCAPE;

		setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
		                                  : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
	}

	public void requestDisconnect()
	{
		final SessionState current = session;
		if (current == null || current.getInstance() == 0)
		{
			finish();
			return;
		}
		final long instance = current.getInstance();
		if (isFinishing() || isDestroyed())
			return;
		new AlertDialog.Builder(this)
		    .setMessage(R.string.cdb_exit_session_msg)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> {
			    connectCancelledByUser = true;
			    LibFreeRDP.disconnect(instance);
		    })
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private void closeSessionActivity(int resultCode)
	{
		// Go back to home activity (and send intent data back to home)
		setResult(resultCode, getIntent());
		finish();
	}

	public void handleBackPressed()
	{
		if (controlPanel != null && controlPanel.isShowing())
		{
			controlPanel.hide();
			return;
		}
		// hide keyboards (if any visible) or send alt+f4 to the session
		if (inputManager != null)
		{
			if (inputManager.handleKeyboardBack())
				return;
			if (inputManager.handleBackAsAltF4())
				return;
		}
		if (System.currentTimeMillis() - backPressedTime < 2000)
		{
			connectCancelledByUser = true;
			if (session != null && session.getInstance() != 0)
				LibFreeRDP.disconnect(session.getInstance());
			else
				finish();
		}
		else
		{
			backPressedTime = System.currentTimeMillis();
			Toast.makeText(this, R.string.session_double_back_to_exit, Toast.LENGTH_SHORT).show();
		}
	}

	@Override public boolean onKeyLongPress(int keyCode, KeyEvent event)
	{
		if (inputManager != null && inputManager.onAndroidKeyLongPress(keyCode))
			return true;
		return super.onKeyLongPress(keyCode, event);
	}

	boolean handleKeyEvent(KeyEvent event)
	{
		return inputManager != null && inputManager.onAndroidKeyEvent(event);
	}

	// android keyboard input handling
	// We always use the unicode value to process input from the android
	// keyboard except if key modifiers
	// (like Win, Alt, Ctrl) are activated. In this case we will send the
	// virtual key code to allow key
	// combinations (like Win + E to open the explorer).
	@Override public boolean onKeyDown(int keycode, KeyEvent event)
	{
		if (keycode == KeyEvent.KEYCODE_BACK || inputManager == null)
			return super.onKeyDown(keycode, event);
		return inputManager.onAndroidKeyEvent(event);
	}

	@Override public boolean onKeyUp(int keycode, KeyEvent event)
	{
		if (keycode == KeyEvent.KEYCODE_BACK || inputManager == null)
			return super.onKeyUp(keycode, event);
		return inputManager.onAndroidKeyEvent(event);
	}

	// onKeyMultiple is called for input of some special characters like umlauts
	// and some symbol characters
	@Override public boolean onKeyMultiple(int keyCode, int repeatCount, KeyEvent event)
	{
		return inputManager != null && inputManager.onAndroidKeyEvent(event);
	}

	// ****************************************************************************
	// KeyboardMapper.KeyProcessingListener — delegated to SessionInputManager

	// ****************************************************************************
	// LibFreeRDP UI event listener implementation
	@Override public void OnSettingsChanged(int width, int height, int bpp)
	{
		if (destroyed)
			return;
		final SessionState current = session;
		if (current == null || current.getInstance() == 0)
			return;
		if (width <= 0 || height <= 0)
			return;

		final Bitmap next;
		try
		{
			if (bpp > 16)
				next = Bitmap.createBitmap(width, height, Config.ARGB_8888);
			else
				next = Bitmap.createBitmap(width, height, Config.RGB_565);
		}
		catch (RuntimeException | OutOfMemoryError e)
		{
			Log.e(TAG, "Failed to allocate remote bitmap " + width + "x" + height, e);
			GlobalApp.notifyConnectionFailure(current.getInstance());
			return;
		}
		bitmap = next;
		current.setSurface(new BitmapDrawable(getResources(), next));
		if (inputManager != null)
			inputManager.setBitmap(next);

		if (networkHud != null)
		{
			networkHud.setConnected();
			networkHud.setDisplay(width, height, bpp);
		}

		if (current.getBookmark() == null || destroyed)
		{
			// Return immediately if we launch from URI
			return;
		}
		// check this settings and initial settings - if they are not equal the
		// server doesn't support our settings
		// FIXME: the additional check (settings.getWidth() != width + 1) is for
		// the RDVH bug fix to avoid accidental notifications
		// (refer to android_freerdp.c for more info on this problem)
		BookmarkBase.ScreenSettings settings = current.getBookmark().getActiveScreenSettings();
		if ((settings.getWidth() != width && settings.getWidth() != width + 1) ||
		    settings.getHeight() != height || settings.getColors() != bpp)
			uiHandler.sendMessage(Message.obtain(
			    null, DISPLAY_TOAST, getResources().getText(R.string.info_capabilities_changed)));
	}

	@Override public void OnGraphicsUpdate(int x, int y, int width, int height)
	{
		if (destroyed)
			return;
		final SessionState current = session;
		final Bitmap surface = bitmap;
		final SessionView view = sessionView;
		if (current == null || current.getInstance() == 0 || surface == null || view == null)
			return;
		if (width <= 0 || height <= 0)
			return;

		if (networkHud != null)
			networkHud.noteFrame();

		LibFreeRDP.updateGraphics(current.getInstance(), surface, x, y, width, height);

		view.addInvalidRegion(new Rect(x, y, x + width, y + height));

		/*
		 * since sessionView can only be modified from the UI thread any
		 * modifications to it need to be scheduled
		 */

		// 已经有一个刷新消息在排队时不必再排：那一条会把当前所有脏区一次性画出来。
		// 服务端画面变化剧烈时（视频、滚动文本）能把 UI 线程的消息量压掉一大截。
		if (!destroyed && !uiHandler.hasMessages(REFRESH_SESSIONVIEW))
			uiHandler.sendEmptyMessage(REFRESH_SESSIONVIEW);
	}

	@Override public void OnReconnecting()
	{
		if (destroyed)
			return;
		if (railManager != null)
			railManager.onSessionEnd();
		if (!destroyed)
			uiHandler.sendMessage(Message.obtain(
			    null, DISPLAY_TOAST, getResources().getText(R.string.info_reconnecting)));
	}

	@Override public void OnGraphicsResize(int width, int height, int bpp)
	{
		if (destroyed)
			return;
		final SessionState current = session;
		if (current == null || current.getInstance() == 0)
			return;
		if (width <= 0 || height <= 0)
			return;
		// replace bitmap
		final Bitmap next;
		try
		{
			if (bpp > 16)
				next = Bitmap.createBitmap(width, height, Config.ARGB_8888);
			else
				next = Bitmap.createBitmap(width, height, Config.RGB_565);
		}
		catch (RuntimeException | OutOfMemoryError e)
		{
			Log.e(TAG, "Failed to allocate resized bitmap " + width + "x" + height, e);
			GlobalApp.notifyConnectionFailure(current.getInstance());
			return;
		}
		bitmap = next;
		current.setSurface(new BitmapDrawable(getResources(), next));

		if (inputManager != null)
			inputManager.setBitmap(next);

		/*
		 * since sessionView can only be modified from the UI thread any
		 * modifications to it need to be scheduled
		 */
		if (!destroyed)
			uiHandler.sendEmptyMessage(GRAPHICS_CHANGED);
	}

	@Override
	public boolean OnAuthenticate(StringBuilder username, StringBuilder domain,
	                              StringBuilder password)
	{
		if (destroyed || dialogs == null)
			return false;
		return dialogs.promptCredentials(username, domain, password);
	}

	@Override
	public boolean OnGatewayAuthenticate(StringBuilder username, StringBuilder domain,
	                                     StringBuilder password)
	{
		if (destroyed || dialogs == null)
			return false;
		return dialogs.promptCredentials(username, domain, password);
	}

	@Override
	public int OnVerifiyCertificateEx(String host, long port, String commonName, String subject,
	                                  String issuer, String fingerprint, long flags)
	{
		if (destroyed || dialogs == null)
			return 0;
		if (ApplicationSettingsActivity.getAcceptAllCertificates(this))
			return 0;
		return dialogs.verifyCertificate(host, port, subject, issuer, fingerprint, flags);
	}

	@Override
	public int OnVerifyChangedCertificateEx(String host, long port, String commonName,
	                                        String subject, String issuer, String fingerprint,
	                                        String oldSubject, String oldIssuer,
	                                        String oldFingerprint, long flags)
	{
		if (destroyed || dialogs == null)
			return 0;
		if (ApplicationSettingsActivity.getAcceptAllCertificates(this))
			return 0;
		return dialogs.verifyChangedCertificate(host, port, subject, issuer, fingerprint, flags);
	}

	@Override public boolean OnExperimentalFeature(int feature)
	{
		if (destroyed)
			return false;
		final String featureKey;
		final String displayName;
		switch (feature)
		{
			case LibFreeRDP.EXPERIMENTAL_REMOTEAPP:
				featureKey = "remoteapp";
				displayName = getString(R.string.experimental_feature_remoteapp);
				break;
			case LibFreeRDP.EXPERIMENTAL_CAMERA:
				featureKey = "camera";
				displayName = getString(R.string.experimental_feature_camera);
				break;
			default:
				return true;
		}
		if (ApplicationSettingsActivity.isExperimentalEnabled(this, featureKey))
			return true;
		// suppress the generic failure toast; the dialog explains the abort
		connectCancelledByUser = true;
		dialogs.showExperimentalBlocked(displayName);
		return false;
	}

	@Override public void OnRemoteClipboardChanged(String data)
	{
		if (destroyed || data == null)
			return;
		if (isClipboardEnabled())
			mClipboardManager.setClipboardData(data);
	}

	@Override public void OnRemoteClipboardHtmlChanged(String text, String html)
	{
		if (destroyed || (text == null && html == null))
			return;
		if (isClipboardEnabled())
			mClipboardManager.setClipboardHtml(text, html);
	}

	@Override public void OnRemoteClipboardImageChanged(byte[] data)
	{
		if (destroyed || data == null)
			return;
		Log.v(TAG, "OnRemoteClipboardImageChanged: " + data.length + " bytes");
		if (isClipboardEnabled())
			mClipboardManager.setClipboardImage(data);
	}

	@Override public void OnPointerSet(int[] pixels, int width, int height, int hotX, int hotY)
	{
		if (destroyed)
			return;
		if (pixels == null || width <= 0 || height <= 0 || pixels.length < width * height)
		{
			uiHandler.sendEmptyMessage(POINTER_SET);
			return;
		}
		Bundle data = new Bundle();
		data.putIntArray("pixels", pixels);
		data.putInt("width", width);
		data.putInt("height", height);
		data.putInt("hotX", hotX);
		data.putInt("hotY", hotY);
		Message msg = uiHandler.obtainMessage(POINTER_SET);
		msg.setData(data);
		uiHandler.sendMessage(msg);
	}

	@Override public void OnPointerSetNull()
	{
		if (!destroyed)
			uiHandler.sendEmptyMessage(POINTER_SET);
	}

	@Override public void OnPointerSetDefault()
	{
		if (destroyed)
			return;
		// 这个回调来自 native 的渲染/输入线程，改 View 的 PointerIcon 必须回到主线程
		uiHandler.post(() -> {
			if (!destroyed && sessionView != null)
				sessionView.setDefaultCursor();
		});
	}

	@Override public void OnRailWindowUpdate(long windowId, int width, int height, int[] pixels)
	{
		if (destroyed || railManager == null || pixels == null)
			return;
		railManager.onWindowUpdate(windowId, width, height, pixels);
	}

	@Override public void OnRailWindowMove(long windowId, int x, int y, int w, int h)
	{
		if (destroyed || railManager == null)
			return;
		railManager.onWindowMove(windowId, x, y, w, h);
	}

	@Override public void OnRailWindowHide(long windowId)
	{
		if (destroyed || railManager == null)
			return;
		railManager.onWindowHide(windowId);
	}

	@Override public void OnRailWindowDestroy(long windowId)
	{
		if (destroyed || railManager == null)
			return;
		railManager.onWindowDestroy(windowId);
	}

	@Override public void OnRailSessionEnd()
	{
		if (destroyed || railManager == null)
			return;
		railManager.onSessionEnd();
	}

	@Override public void OnRailMonitoredDesktop(long[] windowIds, long activeWindowId)
	{
		if (destroyed || railManager == null)
			return;
		railManager.onMonitoredDesktop(windowIds, activeWindowId);
	}

	// ****************************************************************************
	// SessionView.SessionViewListener and TouchPointerView.TouchPointerListener
	// — delegated to SessionInputManager

	@Override public boolean onGenericMotionEvent(MotionEvent e)
	{
		super.onGenericMotionEvent(e);
		if (inputManager != null && inputManager.onGenericMotionEvent(e))
			return true;
		// 指针落在会话画面之外（留白、系统栏让出来的边缘、非交互覆盖层）时，
		// 悬停/侧键/滚轮先到这里：转交给会话画面，远端光标不会在边缘"卡住"。
		if (e.isFromSource(InputDevice.SOURCE_MOUSE))
		{
			final int action = e.getActionMasked();
			if (action == MotionEvent.ACTION_HOVER_MOVE ||
			    action == MotionEvent.ACTION_HOVER_EXIT ||
			    action == MotionEvent.ACTION_BUTTON_PRESS ||
			    action == MotionEvent.ACTION_BUTTON_RELEASE ||
			    action == MotionEvent.ACTION_SCROLL)
				return forwardMouseToSessionView(e);
		}
		return false;
	}

	/**
	 * 鼠标按下/抬起在会话画面之外的分发兜底。
	 *
	 * <p>画面外的留白/padding 没有视图消费 DOWN，Activity 层的默认分发会返回 false；
	 * 这里把鼠标事件按 SessionView 的本地坐标转交给它，由它走与画面内完全相同的
	 * 按键/移动逻辑（坐标最终会被夹到远端画面范围内，也就是贴到最近的那条边）。
	 * 画面之上的可点控件（控制面板、拉手、键盘按键等）在正常分发里已经消费事件，
	 * 不会走到这里，所以不会被抢走。
	 */
	@Override public boolean dispatchTouchEvent(MotionEvent ev)
	{
		final boolean handled = super.dispatchTouchEvent(ev);
		if (!handled && ev.isFromSource(InputDevice.SOURCE_MOUSE))
		{
			final int action = ev.getActionMasked();
			if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
			    action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_CANCEL)
				return forwardMouseToSessionView(ev);
		}
		return handled;
	}

	/** 把 Activity 窗口坐标下的鼠标事件平移成 SessionView 本地坐标后交给它。 */
	private boolean forwardMouseToSessionView(MotionEvent ev)
	{
		if (destroyed || sessionView == null || inputManager == null)
			return false;
		final int action = ev.getActionMasked();
		final int[] loc = new int[2];
		sessionView.getLocationInWindow(loc);
		final MotionEvent copy = MotionEvent.obtain(ev);
		try
		{
			copy.offsetLocation(-loc[0], -loc[1]);
			if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_EXIT ||
			    action == MotionEvent.ACTION_SCROLL || action == MotionEvent.ACTION_BUTTON_PRESS ||
			    action == MotionEvent.ACTION_BUTTON_RELEASE)
				return sessionView.dispatchGenericMotionEvent(copy);
			return sessionView.dispatchTouchEvent(copy);
		}
		finally
		{
			copy.recycle();
		}
	}

	private boolean isClipboardEnabled()
	{
		if (session == null || session.getBookmark() == null)
			return false;
		return session.getBookmark().getAdvancedSettings().getRedirectClipboard();
	}

	// ****************************************************************************
	// ClipboardManagerProxy.OnClipboardChangedListener
	@Override public void onClipboardChanged(String data)
	{
		if (!destroyed && data != null && session != null && session.getInstance() != 0 &&
		    isClipboardEnabled())
			LibFreeRDP.sendClipboardData(session.getInstance(), data);
	}

	@Override public void onClipboardHtmlChanged(String text, String html)
	{
		if (!destroyed && (text != null || html != null) && session != null &&
		    session.getInstance() != 0 && isClipboardEnabled())
			LibFreeRDP.sendClipboardHtmlData(session.getInstance(), text, html);
	}

	@Override public void onClipboardImageChanged(byte[] data, String mimeType)
	{
		if (!destroyed && session != null && session.getInstance() != 0 && data != null &&
		    isClipboardEnabled())
			LibFreeRDP.sendClipboardImageData(session.getInstance(), data, mimeType);
	}

	private void onConnectionStateChanged(SessionViewModel.ConnectionState state)
	{
		if (destroyed || session == null || session.getInstance() == 0)
			return;
		switch (state)
		{
			case CONNECTED:
				onSessionConnected();
				break;
			case FAILED:
				onSessionFailed();
				break;
			case DISCONNECTED:
				onSessionDisconnected();
				break;
			default:
				break;
		}
	}

	private void onSessionConnected()
	{
		Log.v(TAG, "onSessionConnected");
		if (destroyed || session == null || session.getInstance() == 0)
			return;

		if (connectCancelledByUser)
		{
			LibFreeRDP.disconnect(session.getInstance());
			closeSessionActivity(RESULT_CANCELED);
			return;
		}

		// bind session
		bindSession();

		setKeepScreenOnFlag(ApplicationSettingsActivity.getKeepScreenOnWhenConnected(this));

		dialogs.dismissProgress();

		sessionReady = true;
		scheduleCoverCapture();
	}

	private void onSessionFailed()
	{
		Log.v(TAG, "onSessionFailed");
		if (destroyed)
			return;

		sessionReady = false;
		uiHandler.removeCallbacks(coverCaptureRunnable);
		coverBookmarkId = 0;

		// cancel any pending input events
		if (inputManager != null)
			inputManager.cancelPendingEvents();

		dialogs.dismissProgress();

		// 主动 disconnect() 在这个版本里回报的是 FAILED（ERRCONNECT_CONNECT_CANCELLED）
		// 而不是 DISCONNECTED，所以重连请求也要在这里接住
		if (autoReconnecting)
		{
			autoReconnecting = false;
			relaunchForReconnect();
			return;
		}

		// 直接在主线程弹错误提示；不能 post 到 uiHandler，因为随后的 finish / onDestroy
		// 会清空消息队列，提示会被吞掉。
		if (!connectCancelledByUser)
			Toast.makeText(getApplicationContext(), R.string.error_connection_failure,
			               Toast.LENGTH_LONG)
			    .show();

		closeSessionActivity(RESULT_CANCELED);
	}

	private void onSessionDisconnected()
	{
		Log.v(TAG, "onSessionDisconnected");
		if (destroyed)
			return;

		sessionReady = false;
		uiHandler.removeCallbacks(coverCaptureRunnable);

		// cancel any pending input events
		if (inputManager != null)
			inputManager.cancelPendingEvents();

		setKeepScreenOnFlag(false);

		dialogs.dismissProgress();

		if (railManager != null)
			railManager.clear();

		if (autoReconnecting)
		{
			// 不是用户要退出，而是改完设置主动重连：重启一个会话实例接着连
			autoReconnecting = false;
			relaunchForReconnect();
			return;
		}

		if (session != null)
			session.setUIEventListener(null);
		closeSessionActivity(RESULT_OK);
	}

	/** 关掉当前界面、用同一个 Intent 再开一个，交给 processIntent 里的书签交接去连。 */
	private void relaunchForReconnect()
	{
		BookmarkBase pending;
		long token;
		synchronized (SessionActivity.class)
		{
			pending = reconnectBookmark;
			token = reconnectToken;
		}
		if (pending == null || token == 0)
		{
			closeSessionActivity(RESULT_CANCELED);
			return;
		}
		final Intent intent = new Intent(getIntent());
		intent.putExtra(PARAM_RECONNECT_TOKEN, token);
		finish();
		overridePendingTransition(0, 0);
		try
		{
			startActivity(intent);
			overridePendingTransition(0, 0);
		}
		catch (RuntimeException e)
		{
			Log.e(TAG, "Failed to relaunch session", e);
			synchronized (SessionActivity.class)
			{
				if (reconnectToken == token)
				{
					reconnectBookmark = null;
					reconnectToken = 0;
				}
			}
			Toast.makeText(getApplicationContext(), R.string.error_connection_failure,
			               Toast.LENGTH_LONG)
			    .show();
		}
	}
}
