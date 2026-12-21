/*
   Help screen rewritten with the card layout (was a WebView page).

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.utils.CdbUi;

public class HelpActivity extends CdbBaseActivity
{
	private LinearLayout content;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		setContentView(R.layout.activity_help);

		content = findViewById(R.id.content);
		findViewById(R.id.backButton).setOnClickListener(v -> finish());

		buildQuickStart();
		buildGestures();
		buildFaq();
		buildShortcuts();
		buildFooter();
	}

	private void buildQuickStart()
	{
		CdbUi.section(this, content, R.string.cdb_help_group_start);
		LinearLayout card = CdbUi.card(this, content);
		step(card, 1, R.string.cdb_help_step1);
		step(card, 2, R.string.cdb_help_step2);
		step(card, 3, R.string.cdb_help_step3);
	}

	private void buildGestures()
	{
		CdbUi.section(this, content, R.string.cdb_help_group_gesture);
		LinearLayout card = CdbUi.card(this, content);
		infoRow(card, R.string.cdb_help_g1, R.string.cdb_help_g1_desc);
		infoRow(card, R.string.cdb_help_g2, R.string.cdb_help_g2_desc);
		infoRow(card, R.string.cdb_help_g3, R.string.cdb_help_g3_desc);
		infoRow(card, R.string.cdb_help_g4, R.string.cdb_help_g4_desc);
	}

	private void buildFaq()
	{
		CdbUi.section(this, content, R.string.cdb_help_group_faq);
		LinearLayout card = CdbUi.card(this, content);
		infoRow(card, R.string.cdb_help_q1, R.string.cdb_help_a1);
		infoRow(card, R.string.cdb_help_q2, R.string.cdb_help_a2);
		infoRow(card, R.string.cdb_help_q3, R.string.cdb_help_a3);
		infoRow(card, R.string.cdb_help_q4, R.string.cdb_help_a4);
		infoRow(card, R.string.cdb_help_q5, R.string.cdb_help_a5);
	}

	private void buildShortcuts()
	{
		CdbUi.section(this, content, R.string.cdb_help_group_shortcut);
		LinearLayout card = CdbUi.card(this, content);
		shortcut(card, R.string.cdb_help_s1, "Alt + F4");
		shortcut(card, R.string.cdb_help_s2, "Ctrl + Alt + Del");
		shortcut(card, R.string.cdb_help_s3, "Win");
	}

	private void buildFooter()
	{
		TextView footer = new TextView(this);
		footer.setText(R.string.cdb_help_footer);
		footer.setTextSize(12);
		footer.setTextColor(CdbUi.color(this, R.color.cdb_text_3));
		footer.setGravity(Gravity.CENTER);
		footer.setLineSpacing(CdbUi.dp(this, 3), 1f);

		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.topMargin = CdbUi.dp(this, 20);
		lp.leftMargin = CdbUi.dp(this, 12);
		lp.rightMargin = CdbUi.dp(this, 12);
		content.addView(footer, lp);
	}

	private void step(LinearLayout card, int index, @StringRes int textRes)
	{
		if (card.getChildCount() > 0)
			CdbUi.divider(this, card);

		LinearLayout row = new LinearLayout(this);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.TOP);
		row.setPadding(CdbUi.dp(this, 16), CdbUi.dp(this, 13), CdbUi.dp(this, 16), CdbUi.dp(this, 13));
		card.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
		                                                LinearLayout.LayoutParams.WRAP_CONTENT));

		TextView number = new TextView(this);
		number.setText(String.valueOf(index));
		number.setTextSize(12);
		number.setTextColor(0xFFFFFFFF);
		number.setTypeface(Typeface.DEFAULT_BOLD);
		number.setGravity(Gravity.CENTER);
		number.setBackgroundResource(R.drawable.cdb_bg_pill_primary);
		row.addView(number, new LinearLayout.LayoutParams(CdbUi.dp(this, 22), CdbUi.dp(this, 22)));

		TextView text = new TextView(this);
		text.setText(textRes);
		text.setTextSize(14);
		text.setTextColor(CdbUi.color(this, R.color.cdb_text_2));
		text.setLineSpacing(CdbUi.dp(this, 3), 1f);
		LinearLayout.LayoutParams lp =
		    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
		lp.leftMargin = CdbUi.dp(this, 12);
		row.addView(text, lp);
	}

	private void infoRow(LinearLayout card, @StringRes int title, @StringRes int summary)
	{
		CdbUi.row(this, card, getString(title), getString(summary));
	}

	private void shortcut(LinearLayout card, @StringRes int title, String keys)
	{
		LinearLayout row = CdbUi.row(this, card, getString(title), null);

		TextView keycap = new TextView(this);
		keycap.setText(keys);
		keycap.setTextSize(12);
		keycap.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
		keycap.setTextColor(CdbUi.color(this, R.color.cdb_text_2));
		keycap.setBackgroundResource(R.drawable.cdb_bg_keycap);
		keycap.setPadding(CdbUi.dp(this, 9), CdbUi.dp(this, 5), CdbUi.dp(this, 9), CdbUi.dp(this, 5));
		row.addView(keycap, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                                  LinearLayout.LayoutParams.WRAP_CONTENT));
	}
}
