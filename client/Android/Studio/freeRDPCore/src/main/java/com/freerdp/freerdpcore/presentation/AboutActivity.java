/*
   About screen rewritten with the card layout (was a WebView page).

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.services.LibFreeRDP;
import com.freerdp.freerdpcore.utils.CdbUi;

public class AboutActivity extends CdbBaseActivity
{
	private static final String URL_PROJECT = "https://github.com/FreeRDP/FreeRDP";
	private static final String URL_ISSUES = "https://github.com/FreeRDP/FreeRDP/issues";

	private LinearLayout content;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		setContentView(R.layout.activity_about);

		content = findViewById(R.id.content);
		findViewById(R.id.backButton).setOnClickListener(v -> finish());

		buildHero();
		buildVersion();
		buildComponents();
		buildLinks();
		buildFooter();
	}

	private void buildHero()
	{
		LinearLayout card = CdbUi.card(this, content);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		card.setPadding(0, CdbUi.dp(this, 26), 0, CdbUi.dp(this, 24));

		FrameLayout iconWrap = new FrameLayout(this);
		iconWrap.setBackgroundResource(R.drawable.cdb_bg_hero_icon);
		card.addView(iconWrap,
		             new LinearLayout.LayoutParams(CdbUi.dp(this, 66), CdbUi.dp(this, 66)));

		ImageView icon = new ImageView(this);
		icon.setImageResource(R.drawable.ic_launcher_foreground);
		FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(CdbUi.dp(this, 66),
		                                                              CdbUi.dp(this, 66));
		iconWrap.addView(icon, iconLp);

		TextView name = new TextView(this);
		name.setText(R.string.cdb_about_app_name);
		name.setTextSize(20);
		name.setTypeface(Typeface.DEFAULT_BOLD);
		name.setTextColor(CdbUi.color(this, R.color.cdb_text));
		LinearLayout.LayoutParams nameLp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		nameLp.topMargin = CdbUi.dp(this, 14);
		card.addView(name, nameLp);

		TextView tagline = new TextView(this);
		tagline.setText(R.string.cdb_about_tagline);
		tagline.setTextSize(12);
		tagline.setTextColor(CdbUi.color(this, R.color.cdb_text_3));
		LinearLayout.LayoutParams taglineLp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		taglineLp.topMargin = CdbUi.dp(this, 6);
		card.addView(tagline, taglineLp);

		TextView version = new TextView(this);
		version.setText(versionName());
		version.setTextSize(12);
		version.setTypeface(Typeface.DEFAULT_BOLD);
		version.setTextColor(CdbUi.color(this, R.color.cdb_primary));
		version.setBackgroundResource(R.drawable.cdb_bg_pill_soft_primary);
		version.setPadding(CdbUi.dp(this, 12), CdbUi.dp(this, 5), CdbUi.dp(this, 12), CdbUi.dp(this, 5));
		LinearLayout.LayoutParams versionLp =
		    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                  LinearLayout.LayoutParams.WRAP_CONTENT);
		versionLp.topMargin = CdbUi.dp(this, 12);
		card.addView(version, versionLp);
	}

	private void buildVersion()
	{
		CdbUi.section(this, content, R.string.cdb_about_group_version);
		LinearLayout card = CdbUi.card(this, content);

		kvRow(card, R.string.cdb_about_app_version, versionName());
		kvRow(card, R.string.cdb_about_core_version, LibFreeRDP.getVersion());
		kvRow(card, R.string.cdb_about_android, "Android " + Build.VERSION.RELEASE);
		kvRow(card, R.string.cdb_about_device, Build.MODEL);
	}

	private void buildComponents()
	{
		CdbUi.section(this, content, R.string.cdb_about_group_components);
		LinearLayout card = CdbUi.card(this, content);

		kvRow(card, "FreeRDP", "3.35.0");
		kvRow(card, "OpenSSL", "4.0.1");
		kvRow(card, "FFmpeg", "8.1");
		kvRow(card, "OpenH264", "2.6.0");
		kvRow(card, "Opus", "1.5.2");
		kvRow(card, "libwebp", "1.6.0");
		kvRow(card, "libpng", "1.6.58");
		kvRow(card, "libjpeg-turbo", "3.1.4.1");
		kvRow(card, "uriparser", "1.0.2");
		kvRow(card, "cJSON", "1.7.19");

		CdbUi.section(this, content, R.string.cdb_about_license);
		LinearLayout license = CdbUi.card(this, content);
		kvRow(license, R.string.cdb_about_license, getString(R.string.cdb_about_license_value));
	}

	private void buildLinks()
	{
		CdbUi.section(this, content, R.string.cdb_about_group_links);
		LinearLayout card = CdbUi.card(this, content);

		linkRow(card, R.string.cdb_about_project, URL_PROJECT);
		linkRow(card, R.string.cdb_about_issues, URL_ISSUES);
	}

	private void buildFooter()
	{
		TextView footer = new TextView(this);
		footer.setText(R.string.cdb_about_footer);
		footer.setTextSize(11);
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

	private void kvRow(LinearLayout card, int labelRes, String value)
	{
		kvRow(card, getString(labelRes), value);
	}

	private void kvRow(LinearLayout card, String label, String value)
	{
		LinearLayout row = CdbUi.row(this, card, label, null);

		TextView valueView = new TextView(this);
		valueView.setText(value);
		valueView.setTextSize(13);
		valueView.setTextColor(CdbUi.color(this, R.color.cdb_text_3));
		valueView.setSingleLine(true);
		row.addView(valueView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
		                                                    LinearLayout.LayoutParams.WRAP_CONTENT));
	}

	private void linkRow(LinearLayout card, int titleRes, final String url)
	{
		LinearLayout row = CdbUi.row(this, card, getString(titleRes), null);
		row.addView(CdbUi.chevron(this));

		CdbUi.clickable(this, row);
		row.setOnClickListener(v -> {
			try
			{
				startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
			}
			catch (ActivityNotFoundException ignored)
			{
				Toast.makeText(this, url, Toast.LENGTH_LONG).show();
			}
		});
	}

	private String versionName()
	{
		try
		{
			String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
			return name != null ? name : "";
		}
		catch (PackageManager.NameNotFoundException ignored)
		{
			return "";
		}
	}
}
