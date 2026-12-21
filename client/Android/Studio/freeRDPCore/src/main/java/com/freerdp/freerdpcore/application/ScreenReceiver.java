/*
   Helper class to receive notifications when the screen is turned on/off

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.application;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class ScreenReceiver extends BroadcastReceiver
{

	@Override public void onReceive(Context context, Intent intent)
	{
		if (context == null || intent == null)
			return;
		final String action = intent.getAction();
		if (action == null)
			return;
		final Context appContext = context.getApplicationContext();
		if (!(appContext instanceof GlobalApp))
			return;
		GlobalApp app = (GlobalApp)appContext;
		Log.v("ScreenReceiver", "Received action: " + action);
		if (Intent.ACTION_SCREEN_OFF.equals(action))
			app.startDisconnectTimer();
		else if (Intent.ACTION_SCREEN_ON.equals(action))
			GlobalApp.cancelDisconnectTimer();
	}
}
