/*
   Android Mouse Input Mapping

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.utils;

import android.content.Context;

import com.freerdp.freerdpcore.presentation.ApplicationSettingsActivity;

public class Mouse
{

	public final static int PTRFLAGS_LBUTTON = 0x1000;
	public final static int PTRFLAGS_RBUTTON = 0x2000;
	public final static int PTRFLAGS_MBUTTON = 0x4000;

	public final static int PTRFLAGS_DOWN = 0x8000;
	// 带 MOVE 标志的鼠标事件会先更新远端光标位置再执行按键/滚轮，位置和动作在同一条
	// RDP 输入事件里生效。按键事件必须带上它：客户端对移动做了 16ms 节流，若紧挨着
	// 移动之后的点击不带 MOVE，远端会按上一次已发送的位置落点，表现就是"点偏/点空"。
	public final static int PTRFLAGS_MOVE = 0x0800;

	public final static int PTRFLAGS_WHEEL = 0x0200;
	public final static int PTRFLAGS_WHEEL_NEGATIVE = 0x0100;
	public final static int PTRFLAGS_HWHEEL = 0x0400;
	public final static int WHEEL_DELTA = 0x0078; // 120 rotation units = one notch

	/** 滚轮事件（纵向/横向）不携带指针坐标，不能用来更新光标位置。 */
	public static boolean isWheelFlags(int flags)
	{
		return (flags & (PTRFLAGS_WHEEL | PTRFLAGS_HWHEEL)) != 0;
	}

	public static int getLeftButtonEvent(Context context, boolean down)
	{
		if (ApplicationSettingsActivity.getSwapMouseButtons(context))
			return (PTRFLAGS_RBUTTON | (down ? PTRFLAGS_DOWN : 0));
		else
			return (PTRFLAGS_LBUTTON | (down ? PTRFLAGS_DOWN : 0));
	}

	public static int getRightButtonEvent(Context context, boolean down)
	{
		if (ApplicationSettingsActivity.getSwapMouseButtons(context))
			return (PTRFLAGS_LBUTTON | (down ? PTRFLAGS_DOWN : 0));
		else
			return (PTRFLAGS_RBUTTON | (down ? PTRFLAGS_DOWN : 0));
	}

	public static int getMiddleButtonEvent(boolean down)
	{
		return (PTRFLAGS_MBUTTON | (down ? PTRFLAGS_DOWN : 0));
	}

	public static int getMoveEvent()
	{
		return PTRFLAGS_MOVE;
	}

	public static int getScrollEvent(Context context, boolean down)
	{
		return getScrollEvent(context, down ? -WHEEL_DELTA : WHEEL_DELTA);
	}

	// amount: signed wheel rotation units (positive = scroll up, negative = scroll down)
	public static int getScrollEvent(Context context, int amount)
	{
		if (ApplicationSettingsActivity.getInvertScrolling(context))
			amount = -amount;
		return wheelEvent(PTRFLAGS_WHEEL, amount);
	}

	public static int getHScrollEvent(Context context, boolean right)
	{
		// 与纵向保持同一套符号约定：默认（反转滚动方向 = 开）下 right=true 得到
		// +WHEEL_DELTA → RDP HWHEEL 正值 = 向右。之前传的是 +WHEEL_DELTA，被默认的
		// "反转"再取反后变成负值（向左），物理鼠标横向滚轮方向是反的。
		return getHScrollEvent(context, right ? -WHEEL_DELTA : WHEEL_DELTA);
	}

	public static int getHScrollEvent(Context context, int amount)
	{
		if (ApplicationSettingsActivity.getInvertScrolling(context))
			amount = -amount;
		return wheelEvent(PTRFLAGS_HWHEEL, amount);
	}

	private static int wheelEvent(int wheelFlag, int amount)
	{
		int flags = wheelFlag;
		if (amount < 0)
			flags |= PTRFLAGS_WHEEL_NEGATIVE;
		return flags | (amount & 0xFF);
	}
}
