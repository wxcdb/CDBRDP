/*
   Small helpers that build the card layout programmatically.

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.utils;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import com.freerdp.freerdpcore.R;

public final class CdbUi
{
	private CdbUi()
	{
	}

	public static int dp(Context context, float value)
	{
		return Math.round(value * context.getResources().getDisplayMetrics().density);
	}

	public static int color(Context context, int colorRes)
	{
		return ContextCompat.getColor(context, colorRes);
	}

	/** Small bold caption that introduces a card group. */
	public static void section(Context context, LinearLayout parent, @StringRes int title)
	{
		TextView view = new TextView(context);
		view.setText(title);
		view.setTextSize(13);
		view.setTypeface(Typeface.DEFAULT_BOLD);
		view.setTextColor(color(context, R.color.cdb_text_2));

		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.topMargin = dp(context, 18);
		lp.bottomMargin = dp(context, 8);
		lp.leftMargin = dp(context, 4);
		parent.addView(view, lp);
	}

	public static LinearLayout card(Context context, LinearLayout parent)
	{
		LinearLayout card = new LinearLayout(context);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundResource(R.drawable.cdb_bg_card);
		parent.addView(card, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                                   LinearLayout.LayoutParams.WRAP_CONTENT));
		return card;
	}

	/** Standard two line row. Adds a divider when the card already has content. */
	public static LinearLayout row(Context context, LinearLayout card, CharSequence title,
	                               CharSequence summary)
	{
		if (card.getChildCount() > 0)
			divider(context, card);

		LinearLayout row = new LinearLayout(context);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setMinimumHeight(dp(context, 56));
		row.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
		card.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                                LinearLayout.LayoutParams.WRAP_CONTENT));

		LinearLayout column = new LinearLayout(context);
		column.setOrientation(LinearLayout.VERTICAL);
		row.addView(column, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT,
		                                                  1f));

		TextView titleView = new TextView(context);
		titleView.setText(title);
		titleView.setTextSize(15);
		titleView.setTextColor(color(context, R.color.cdb_text));
		column.addView(titleView);

		if (summary != null && summary.length() > 0)
		{
			TextView summaryView = new TextView(context);
			summaryView.setText(summary);
			summaryView.setTextSize(12);
			summaryView.setTextColor(color(context, R.color.cdb_text_3));
			summaryView.setLineSpacing(dp(context, 3), 1f);
			LinearLayout.LayoutParams lp =
			    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
			                                  LinearLayout.LayoutParams.WRAP_CONTENT);
			lp.topMargin = dp(context, 4);
			column.addView(summaryView, lp);
		}

		return row;
	}

	public static void divider(Context context, LinearLayout card)
	{
		View view = new View(context);
		view.setBackgroundColor(color(context, R.color.cdb_divider));
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                  Math.max(1, dp(context, 0.5f)));
		lp.leftMargin = dp(context, 16);
		lp.rightMargin = dp(context, 16);
		card.addView(view, lp);
	}

	public static void clickable(Context context, View view)
	{
		TypedValue value = new TypedValue();
		context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
		view.setBackgroundResource(value.resourceId);
		view.setClickable(true);
	}

	public static ImageView chevron(Context context)
	{
		ImageView view = new ImageView(context);
		view.setImageResource(R.drawable.cdb_ic_chevron_right);
		view.setColorFilter(color(context, R.color.cdb_chevron));
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(context, 18), dp(context, 18));
		lp.leftMargin = dp(context, 6);
		view.setLayoutParams(lp);
		return view;
	}
}
