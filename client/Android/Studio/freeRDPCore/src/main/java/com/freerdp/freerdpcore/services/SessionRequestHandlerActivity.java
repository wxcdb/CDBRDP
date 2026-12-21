/*
   SessionRequestHandlerActivity

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.services;

import android.app.SearchManager;
import android.content.Intent;
import android.os.Bundle;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.presentation.BookmarkActivity;
import com.freerdp.freerdpcore.presentation.CdbBaseActivity;
import com.freerdp.freerdpcore.presentation.SessionActivity;

public class SessionRequestHandlerActivity extends CdbBaseActivity
{
	private final ActivityResultLauncher<Intent> launcher =
	    registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
		    setResult(result.getResultCode());
		    finish();
	    });

	private boolean handling = false;

	@Override public void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		handleIntent(getIntent());
	}

	@Override protected void onNewIntent(Intent intent)
	{
		super.onNewIntent(intent);
		setIntent(intent);
		if (!handling)
			handleIntent(intent);
	}

	private void startSessionWithConnectionReference(String refStr)
	{
		if (refStr == null || refStr.isEmpty())
		{
			finish();
			return;
		}
		Bundle bundle = new Bundle();
		bundle.putString(SessionActivity.PARAM_CONNECTION_REFERENCE, refStr);
		Intent sessionIntent = new Intent(this, SessionActivity.class);
		sessionIntent.putExtras(bundle);
		handling = true;
		try
		{
			launcher.launch(sessionIntent);
		}
		catch (RuntimeException e)
		{
			handling = false;
			finish();
		}
	}

	private void editBookmarkWithConnectionReference(String refStr)
	{
		if (refStr == null || refStr.isEmpty())
		{
			finish();
			return;
		}
		Bundle bundle = new Bundle();
		bundle.putString(BookmarkActivity.PARAM_CONNECTION_REFERENCE, refStr);
		Intent bookmarkIntent = new Intent(this, BookmarkActivity.class);
		bookmarkIntent.putExtras(bundle);
		handling = true;
		try
		{
			launcher.launch(bookmarkIntent);
		}
		catch (RuntimeException e)
		{
			handling = false;
			finish();
		}
	}

	private void handleIntent(Intent intent)
	{
		if (intent == null)
		{
			finish();
			return;
		}
		final String action = intent.getAction();
		if (Intent.ACTION_SEARCH.equals(action))
		{
			String query = intent.getStringExtra(SearchManager.QUERY);
			if (query == null || query.trim().isEmpty())
			{
				finish();
				return;
			}
			startSessionWithConnectionReference(
			    ConnectionReference.getHostnameReference(query.trim()));
		}
		else if (Intent.ACTION_VIEW.equals(action))
		{
			startSessionWithConnectionReference(intent.getDataString());
		}
		else if (Intent.ACTION_EDIT.equals(action))
		{
			editBookmarkWithConnectionReference(intent.getDataString());
		}
		else
		{
			finish();
		}
	}
}