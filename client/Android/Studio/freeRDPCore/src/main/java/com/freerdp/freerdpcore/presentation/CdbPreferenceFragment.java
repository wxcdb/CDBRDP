package com.freerdp.freerdpcore.presentation;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceFragmentCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.freerdp.freerdpcore.utils.PreferenceRowDecoration;

/**
 * 所有设置类页面的基类：统一应用 卡片风格的分组卡片（绘制层实现，不影响点击）。
 */
public abstract class CdbPreferenceFragment extends PreferenceFragmentCompat
{
	@Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
	{
		super.onViewCreated(view, savedInstanceState);

		final RecyclerView list = getListView();
		if (list == null)
			return;

		// PreferenceFragmentCompat 在 super.onViewCreated 里会挂上它自带的 DividerDecoration
		// （整屏宽的通栏灰线）。开启 R8 混淆后这个内部类会被改名，不能按类名判断，
		// 因此直接移除所有不是 PreferenceRowDecoration 的装饰。
		removeForeignDecorations(list);

		// view 重建时避免重复添加自己的装饰
		boolean attached = false;
		for (int i = 0; i < list.getItemDecorationCount(); i++)
		{
			if (list.getItemDecorationAt(i) instanceof PreferenceRowDecoration)
			{
				attached = true;
				break;
			}
		}
		if (!attached)
			list.addItemDecoration(new PreferenceRowDecoration(requireContext()));

		final int bottom = Math.round(24 * getResources().getDisplayMetrics().density);
		list.setClipToPadding(false);
		list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), bottom);
	}

	private static void removeForeignDecorations(RecyclerView list)
	{
		for (int i = list.getItemDecorationCount() - 1; i >= 0; i--)
		{
			final RecyclerView.ItemDecoration decoration = list.getItemDecorationAt(i);
			if (decoration == null)
				continue;
			if (!(decoration instanceof PreferenceRowDecoration))
				list.removeItemDecorationAt(i);
		}
	}
}
