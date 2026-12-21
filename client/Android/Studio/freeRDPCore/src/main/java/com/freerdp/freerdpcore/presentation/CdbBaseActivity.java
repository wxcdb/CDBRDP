/*
   Base activity that applies the in-app font scale setting to the whole UI.

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.content.Context;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatActivity;

public class CdbBaseActivity extends AppCompatActivity
{
	private float appliedFontScale = 1.0f;

	@Override protected void attachBaseContext(Context newBase)
	{
		appliedFontScale = ApplicationSettingsActivity.getFontScale(newBase);
		Configuration override = new Configuration(newBase.getResources().getConfiguration());
		override.fontScale = appliedFontScale;
		super.attachBaseContext(newBase.createConfigurationContext(override));
	}

	@Override protected void onResume()
	{
		super.onResume();
		float wanted = ApplicationSettingsActivity.getFontScale(this);
		if (Math.abs(wanted - appliedFontScale) > 0.001f)
			recreate();
	}
}