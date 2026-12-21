package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.hardware.input.InputManager;
import android.view.InputDevice;

/**
 * 物理鼠标（或带鼠标能力的触控板/OTG 接收器）是否接在设备上。
 *
 * <p>存在的意义：应用自带的「触控板指针」（TouchPointerView）是一个铺满全屏的覆盖层，
 * 鼠标接上以后它会把点击全部吃掉——光标能跟着动，但点下去是在覆盖层自己的光标位置生效，
 * 表现就是「鼠标只能移动、点不动」，同时屏幕上还会出现两个鼠标。
 *
 * <p>所以插着鼠标时要把覆盖层收起来，拔掉再恢复用户原本的设置。
 */
public class PhysicalMouseWatcher implements InputManager.InputDeviceListener
{
	public interface Callback
	{
		/** 物理鼠标接入（attached=true）或拔掉（false）。只在真正变化时回调。 */
		void onPhysicalMouseChanged(boolean attached);
	}

	private final Context context;
	private final Callback callback;
	private InputManager inputManager;
	private boolean attached = false;
	private boolean started = false;

	public PhysicalMouseWatcher(Context context, Callback callback)
	{
		this.context = context.getApplicationContext();
		this.callback = callback;
	}

	/** 静态查询，不依赖监听器，给探针页之类的地方用。 */
	public static boolean isMouseAttached(Context context)
	{
		final InputManager im =
		    (InputManager)context.getSystemService(Context.INPUT_SERVICE);
		if (im == null)
			return false;
		for (int id : im.getInputDeviceIds())
		{
			final InputDevice device = im.getInputDevice(id);
			if (device == null)
				continue;
			final int sources = device.getSources();
			// 只要报得出 SOURCE_MOUSE 就算；虚拟设备（模拟器注入、系统合成的）
			// 不算，否则模拟器里永远认为插着鼠标。
			if ((sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE &&
			    !device.isVirtual())
				return true;
		}
		return false;
	}

	public void start()
	{
		if (started)
			return;
		inputManager = (InputManager)context.getSystemService(Context.INPUT_SERVICE);
		if (inputManager != null)
			inputManager.registerInputDeviceListener(this, null);
		started = true;
		// 不强制回调：启动时本来就没鼠标，不该报一次"拔出"，只在真实变化时通知
		evaluate(false);
	}

	public void stop()
	{
		if (!started)
			return;
		if (inputManager != null)
			inputManager.unregisterInputDeviceListener(this);
		started = false;
	}

	public boolean isMouseAttached()
	{
		return attached;
	}

	private void evaluate(boolean force)
	{
		final boolean now = isMouseAttached(context);
		if (!force && now == attached)
			return;
		attached = now;
		if (callback != null)
			callback.onPhysicalMouseChanged(now);
	}

	@Override public void onInputDeviceAdded(int deviceId)
	{
		evaluate(false);
	}

	@Override public void onInputDeviceRemoved(int deviceId)
	{
		evaluate(false);
	}

	@Override public void onInputDeviceChanged(int deviceId)
	{
		evaluate(false);
	}
}