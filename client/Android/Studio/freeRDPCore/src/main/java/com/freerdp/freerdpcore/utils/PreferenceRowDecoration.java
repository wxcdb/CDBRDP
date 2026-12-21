package com.freerdp.freerdpcore.utils;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceGroupAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.freerdp.freerdpcore.R;

/**
 * 在绘制层把原生 Preference 列表整理成 iOS 风格的分组卡片：
 * 同一 PreferenceGroup 内的行拼成一张圆角白卡，行与行之间只有一条 1dp 分割线，
 * 圆角只出现在组的第一行与最后一行。
 *
 * 关键：完全不修改 itemView 的背景、clickable、foreground 等属性，
 * 只在 onDraw 里画矩形，因此不会打断原生点击、ripple 与滚动复用。
 */
public class PreferenceRowDecoration extends RecyclerView.ItemDecoration
{
	private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path path = new Path();
	private final RectF rect = new RectF();

	private final float radius;
	private final float sideInset;
	private final float lineInset;
	private final float lineHeight;

	public PreferenceRowDecoration(@NonNull Context context)
	{
		radius = dp(context, 20);
		sideInset = dp(context, 16);
		lineInset = dp(context, 16);
		lineHeight = Math.max(1f, dp(context, 1));

		cardPaint.setStyle(Paint.Style.FILL);
		cardPaint.setColor(ContextCompat.getColor(context, R.color.cdb_surface));

		borderPaint.setStyle(Paint.Style.STROKE);
		borderPaint.setStrokeWidth(Math.max(1f, dp(context, 1)));
		borderPaint.setColor(ContextCompat.getColor(context, R.color.cdb_stroke));

		linePaint.setStyle(Paint.Style.FILL);
		linePaint.setColor(ContextCompat.getColor(context, R.color.cdb_row_line));

	}

	private static float dp(Context context, float value)
	{
		return value * context.getResources().getDisplayMetrics().density;
	}

	@SuppressLint("RestrictedApi")
	@Override public void onDraw(@NonNull Canvas canvas, @NonNull RecyclerView parent,
	                             @NonNull RecyclerView.State state)
	{
		final RecyclerView.Adapter<?> adapter = parent.getAdapter();
		if (!(adapter instanceof PreferenceGroupAdapter))
			return;

		final PreferenceGroupAdapter preferenceAdapter = (PreferenceGroupAdapter)adapter;
		final int childCount = parent.getChildCount();

		for (int i = 0; i < childCount; i++)
		{
			final View child = parent.getChildAt(i);
			final int position = parent.getChildAdapterPosition(child);
			if (position == RecyclerView.NO_POSITION || child.getHeight() <= 0)
				continue;

			Preference preference;
			try
			{
				preference = preferenceAdapter.getItem(position);
			}
			catch (RuntimeException e)
			{
				continue;
			}

			// 分组标题不参与卡片
			if (preference == null || preference instanceof PreferenceCategory)
				continue;

			final PreferenceGroup group = preference.getParent();
			boolean first = true;
			boolean last = true;
			if (group != null)
			{
				final int size = group.getPreferenceCount();
				int index = -1;
				for (int j = 0; j < size; j++)
				{
					if (group.getPreference(j) == preference)
					{
						index = j;
						break;
					}
				}
				if (index >= 0)
				{
					first = (index == 0);
					last = (index == size - 1);
				}
			}

			rect.set(child.getLeft() + sideInset, child.getTop(), child.getRight() - sideInset,
			         child.getBottom());

			final float topLeft = first ? radius : 0f;
			final float topRight = first ? radius : 0f;
			final float bottomRight = last ? radius : 0f;
			final float bottomLeft = last ? radius : 0f;

			path.reset();
			path.addRoundRect(rect,
			                  new float[] { topLeft, topLeft, topRight, topRight, bottomRight,
			                                bottomRight, bottomLeft, bottomLeft },
			                  Path.Direction.CW);
			canvas.drawPath(path, cardPaint);
			canvas.drawPath(path, borderPaint);

			// 分割线：除组尾外每行底部一条，从文字左边缘开始
			if (!last)
			{
				final float bottom = rect.bottom;
				canvas.drawRect(rect.left + lineInset, bottom - lineHeight, rect.right, bottom,
				                linePaint);
			}
		}
	}
}
