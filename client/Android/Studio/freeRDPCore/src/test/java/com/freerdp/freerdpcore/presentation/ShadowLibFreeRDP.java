package com.freerdp.freerdpcore.presentation;

import com.freerdp.freerdpcore.services.LibFreeRDP;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.util.ArrayList;
import java.util.List;

/**
 * 把 native 的 sendCursorEvent 换成内存记录，只用于单元测试观察 SessionInputManager
 * 实际下发的 (x, y, flags)；不加载 .so，也不碰真实会话。
 */
@Implements(LibFreeRDP.class)
public class ShadowLibFreeRDP
{
	public static final List<int[]> events = new ArrayList<>();

	public static void reset()
	{
		events.clear();
	}

	@Implementation
	public static boolean sendCursorEvent(long inst, int x, int y, int flags)
	{
		events.add(new int[] { x, y, flags });
		return true;
	}

	// LibFreeRDP 的静态代码块要在类初始化时读 native 版本号；JVM 单测里没有 .so，
	// 这里给出与 APK 一致的版本（3.35.0，满足 >= 2.5.x 的要求），让类能正常初始化。
	@Implementation
	public static String freerdp_get_jni_version()
	{
		return "3.35.0";
	}

	@Implementation
	public static boolean freerdp_has_h264()
	{
		return false;
	}

	@Implementation
	public static boolean freerdp_has_camera_redirection()
	{
		return false;
	}
}
