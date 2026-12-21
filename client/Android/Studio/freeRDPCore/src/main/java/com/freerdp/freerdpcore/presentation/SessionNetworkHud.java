package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.services.LibFreeRDP;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 会话左上角的网络 / 画面信息。
 *
 * 只读几个整数，每秒在 UI 线程取一次，不参与渲染线程的同步。
 * 布局完全透明：窄列多行，每行一个信息，左侧标签右侧值，靠阴影保证可读性。
 */
public class SessionNetworkHud
{
	public interface InstanceProvider
	{
		long getInstance();
	}

	private static final long REFRESH_INTERVAL = 1000;

	private static final int COLOR_GOOD = 0xFF34C759;
	private static final int COLOR_OK = 0xFFFF9F0A;
	private static final int COLOR_BAD = 0xFFFF453A;
	private static final int COLOR_IDLE = 0xFF8E8E93;

	private final Activity activity;
	private final InstanceProvider provider;
	private final View root;
	private final View dot;
	private final TextView networkText;
	private final TextView protocolText;
	private final TextView qualityText;
	private final TextView trafficText;
	private final TextView fpsText;

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Runnable ticker = this::tick;

	private volatile boolean running;
	private volatile boolean connected;
	private volatile boolean released;
	private final AtomicInteger frames = new AtomicInteger(0);
	private long lastInBytes = -1;
	private long lastSampleTime;
	private int insetLeft;
	private int insetTop;
	private volatile int width;
	private volatile int height;
	// 上一次真正写进界面的值：相同就跳过，避免每秒重复排版
	private int lastDisplayWidth = -1;
	private int lastDisplayHeight = -1;
	private int lastDotColor = 0;

	private boolean enabled = true;

	public SessionNetworkHud(Activity activity, InstanceProvider provider)
	{
		this.activity = activity;
		this.provider = provider;
		root = activity.findViewById(R.id.hudRoot);
		dot = activity.findViewById(R.id.hudDot);
		networkText = activity.findViewById(R.id.hudNetwork);
		protocolText = activity.findViewById(R.id.hudProtocol);
		qualityText = activity.findViewById(R.id.hudQuality);
		trafficText = activity.findViewById(R.id.hudTraffic);
		fpsText = activity.findViewById(R.id.hudFps);

		if (root != null)
			applyInsets();
	}

	/**
	 * FreeRDP 的连接回调（OnSettingsChanged 等）跑在连接线程而不是主线程，
	 * 直接 setText 会抛 CalledFromWrongThreadException 把进程带崩，所以
	 * 所有触碰 View 的动作都回到主线程执行。
	 */
	private void postUi(Runnable action)
	{
		if (released)
			return;
		if (Looper.myLooper() == Looper.getMainLooper())
			action.run();
		else
			handler.post(() -> {
				if (!released)
					action.run();
			});
	}

	public void start()
	{
		if (released || running || root == null)
			return;
		running = true;
		lastInBytes = -1;
		lastSampleTime = 0;
		applyVisibility();
		handler.post(ticker);
	}

	public void stop()
	{
		running = false;
		handler.removeCallbacks(ticker);
	}

	/** Stops ticking and drops any queued UI callbacks; called from Activity.onDestroy. */
	public void release()
	{
		released = true;
		running = false;
		handler.removeCallbacksAndMessages(null);
	}

	/** 设置或面板里关掉浮层时立即生效，不必重连。 */
	public void setEnabled(boolean enabled)
	{
		this.enabled = enabled;
		applyVisibility();
	}

	private void applyVisibility()
	{
		if (released || root == null)
			return;
		root.setVisibility(enabled ? View.VISIBLE : View.GONE);
	}

	/** 每收到一次图形更新累加一次，用于估算实际渲染帧率。 */
	public void noteFrame()
	{
		if (released)
			return;
		frames.incrementAndGet();
	}

	public void setDisplay(final int width, final int height, final int bpp)
	{
		this.width = width;
		this.height = height;
		postUi(this::renderDisplay);
	}

	private void renderDisplay()
	{
		if (released || qualityText == null || width <= 0 || height <= 0)
			return;
		// 分辨率只在切换时变，别每秒重新格式化和排版一次
		if (width == lastDisplayWidth && height == lastDisplayHeight)
			return;
		lastDisplayWidth = width;
		lastDisplayHeight = height;
		qualityText.setText(activity.getString(R.string.cdb_hud_quality, width, height));
	}

	/** 连接建立后调用：延迟为 0 时区分“服务器未上报”和“还没连上”。 */
	public void setConnected()
	{
		connected = true;
	}

	public void setInsets(int left, int top)
	{
		insetLeft = left;
		insetTop = top;
		applyInsets();
	}

	private void applyInsets()
	{
		if (root == null || !(root.getLayoutParams() instanceof RelativeLayout.LayoutParams))
			return;
		RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams)root.getLayoutParams();
		// 贴死屏幕左边：横向不留任何内边距（只避开刘海安全区）
		lp.setMarginStart(insetLeft);
		lp.topMargin = dp(3) + insetTop;
		root.setLayoutParams(lp);
	}

	private void tick()
	{
		if (!running || released)
			return;

		final long now = SystemClock.elapsedRealtime();
		final long instance = provider.getInstance();
		final long[] stats = instance != 0 ? LibFreeRDP.getNetworkStats(instance) : null;

		if (stats == null)
		{
			setText(protocolText, activity.getString(R.string.cdb_hud_tcp));
			setText(networkText, activity.getString(R.string.cdb_hud_unknown));
			setDotColor(COLOR_IDLE);
		}
		else
		{
			updateNetwork(stats);
			updateTraffic(stats, now);
		}

		setText(fpsText, activity.getString(R.string.cdb_hud_fps, frames.getAndSet(0)));
		renderDisplay();

		if (running)
			handler.postDelayed(ticker, REFRESH_INTERVAL);
	}

	/**
	 * HUD 每秒刷新一次，但多数时候数字没变。内容是同一个字符串时跳过 setText：
	 * 否则 TextView 每秒都会重排一次，浮层压在画面上会带出一帧抖动。
	 */
	private void setText(TextView view, String text)
	{
		if (released || view == null)
			return;
		if (Looper.myLooper() == Looper.getMainLooper())
		{
			if (text.equals(view.getTag()))
				return;
			view.setTag(text);
			view.setText(text);
		}
		else
		{
			view.post(() -> setText(view, text));
		}
	}

	private void updateNetwork(long[] stats)
	{
		final long tunnel = stats[0];
		final long rtt = stats[1];

		// 0 = NONE, 1 = PENDING, 2 = READY
		if (tunnel == 2)
			setText(protocolText, activity.getString(R.string.cdb_hud_udp));
		else if (tunnel == 1)
			setText(protocolText, activity.getString(R.string.cdb_hud_udp_pending));
		else
			setText(protocolText, activity.getString(R.string.cdb_hud_tcp));

		if (rtt <= 0)
		{
			// 服务器还没上报 RTT：只留一个占位符，不写任何文字描述
			setText(networkText, activity.getString(R.string.cdb_hud_unknown));
			setDotColor(connected ? COLOR_OK : COLOR_IDLE);
			return;
		}

		final int color;
		if (rtt < 60)
			color = COLOR_GOOD;
		else if (rtt < 150)
			color = COLOR_OK;
		else
			color = COLOR_BAD;

		// 延迟就在协议后面，单位跟着数字，不带任何文字标签
		setText(networkText, activity.getString(R.string.cdb_hud_latency, rtt));
		setDotColor(color);
	}

	private void updateTraffic(long[] stats, long now)
	{
		final long inBytes = stats[3];
		double mbps = 0;
		if (lastInBytes >= 0 && lastSampleTime > 0 && now > lastSampleTime)
		{
			final double seconds = (now - lastSampleTime) / 1000.0;
			mbps = ((inBytes - lastInBytes) * 8.0) / seconds / 1000000.0;
			if (mbps < 0)
				mbps = 0;
		}
		lastInBytes = inBytes;
		lastSampleTime = now;

		final String rate = mbps >= 1 ? String.format(Locale.US, "%.1f Mbps", mbps)
		                              : String.format(Locale.US, "%.0f kbps", mbps * 1000);
		setText(trafficText, activity.getString(R.string.cdb_hud_traffic, rate));
	}

	private void setDotColor(int color)
	{
		if (released || dot == null || color == lastDotColor)
			return;
		lastDotColor = color;
		final Runnable action = () -> dot.setBackgroundTintList(ColorStateList.valueOf(color));
		if (Looper.myLooper() == Looper.getMainLooper())
			action.run();
		else
			handler.post(action);
	}

	private int dp(int value)
	{
		return Math.round(value * activity.getResources().getDisplayMetrics().density);
	}
}
