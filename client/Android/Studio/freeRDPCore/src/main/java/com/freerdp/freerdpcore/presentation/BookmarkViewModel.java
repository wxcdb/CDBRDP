/*
 * ViewModel for BookmarkActivity — handles asynchronous data loading and saving, keeping database
 * and file I/O off the main thread.
 *
 * Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>
 *
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * http://mozilla.org/MPL/2.0/.
 */

package com.freerdp.freerdpcore.presentation;

import android.app.Application;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.freerdp.freerdpcore.data.AppDatabase;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.services.ManualBookmarkGateway;
import com.freerdp.freerdpcore.utils.RDPFileHelper;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public class BookmarkViewModel extends AndroidViewModel
{
	private static final String TAG = "BookmarkViewModel";

	// LiveData for observing state changes from the Activity
	private final MutableLiveData<BookmarkBase> bookmarkLiveData = new MutableLiveData<>();
	private final MutableLiveData<Boolean> saveCompleteEvent = new MutableLiveData<>();

	private boolean settingsChanged = false;
	private boolean newBookmark = false;

	// Single-thread executor handles Room DB and File parsing off the UI thread
	private final ExecutorService executor = Executors.newSingleThreadExecutor();

	private final ManualBookmarkGateway manualBookmarkGateway;

	public BookmarkViewModel(@NonNull Application application)
	{
		super(application);
		manualBookmarkGateway =
		    new ManualBookmarkGateway(AppDatabase.getInstance(application).bookmarkDao());
	}

	public LiveData<BookmarkBase> getBookmarkLiveData()
	{
		return bookmarkLiveData;
	}

	public LiveData<Boolean> getSaveCompleteEvent()
	{
		return saveCompleteEvent;
	}

	public BookmarkBase getBookmark()
	{
		return bookmarkLiveData.getValue();
	}

	public boolean isSettingsChanged()
	{
		return settingsChanged;
	}

	public void setSettingsChanged(boolean changed)
	{
		settingsChanged = changed;
	}

	public boolean isNewBookmark()
	{
		return newBookmark;
	}

	public void setNewBookmark(boolean isNew)
	{
		newBookmark = isNew;
	}

	// -------------------------------------------------------------------------
	// Async Operations
	// -------------------------------------------------------------------------

	public void loadBookmark(Bundle bundle, SharedPreferences prefs)
	{
		if (bookmarkLiveData.getValue() != null)
			return;

		try
		{
			executor.execute(() -> {
				BookmarkBase bookmark = null;
				boolean isNew = false;

				if (bundle != null && bundle.containsKey(BookmarkActivity.PARAM_CONNECTION_REFERENCE))
				{
					final String refStr =
					    bundle.getString(BookmarkActivity.PARAM_CONNECTION_REFERENCE);
					try
					{
						if (ConnectionReference.isBookmarkReference(refStr))
						{
							long id = ConnectionReference.getBookmarkId(refStr);
							if (id >= 0)
								bookmark = manualBookmarkGateway.findById(id);
						}
						else if (ConnectionReference.isHostnameReference(refStr))
						{
							String target = ConnectionReference.getHostname(refStr).trim();
							bookmark = new BookmarkBase();
							bookmark.setLabel(target);
							bookmark.setHostname(ConnectionReference.getHostWithoutPort(target));
							bookmark.setPort(
							    ConnectionReference.getPortFromAddress(target, 3389));
							isNew = true;
						}
						else if (ConnectionReference.isFileReference(refStr))
						{
							String fileRef = ConnectionReference.getFile(refStr).trim();
							bookmark = new BookmarkBase();
							isNew = true;
							bookmark.setLabel(extractFileLabel(fileRef));
							try (InputStream in = openRdpStream(Uri.parse(fileRef)))
							{
								RDPFileHelper.importFrom(in, bookmark);
							}
						}
					}
					catch (Exception e)
					{
						Log.e(TAG, "Failed loading connection reference", e);
						if (bookmark == null)
						{
							bookmark = new BookmarkBase();
							isNew = true;
						}
					}
				}

				if (bookmark == null)
				{
					bookmark = new BookmarkBase();
					isNew = true;
				}

				sanitize(bookmark);

				this.newBookmark = isNew;
				this.settingsChanged = false;

				// Clear TEMP SharedPreferences and write fresh data BEFORE posting to UI
				prefs.edit().clear().apply();
				bookmark.writeToSharedPreferences(prefs);

				// Notify Activity that loading is complete on the Main Thread
				bookmarkLiveData.postValue(bookmark);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	private static void sanitize(BookmarkBase bookmark)
	{
		String label = bookmark.getLabel();
		if (label != null)
			bookmark.setLabel(label.trim());
		String host = bookmark.getHostname();
		if (host != null)
			bookmark.setHostname(host.trim());
		if (bookmark.getPort() < 1 || bookmark.getPort() > 65535)
			bookmark.setPort(3389);
		String gatewayHost = bookmark.getGatewaySettings().getHostname();
		if (gatewayHost != null)
			bookmark.getGatewaySettings().setHostname(gatewayHost.trim());
		if (bookmark.getGatewaySettings().getPort() < 1 ||
		    bookmark.getGatewaySettings().getPort() > 65535)
			bookmark.getGatewaySettings().setPort(443);
	}

	private static String extractFileLabel(String fileRef)
	{
		Uri uri = Uri.parse(fileRef);
		String name = uri.getLastPathSegment();
		if (name == null || name.isEmpty())
		{
			String path = uri.getPath();
			if (path != null && !path.isEmpty())
				name = new File(path).getName();
			else
				name = new File(fileRef).getName();
		}
		try
		{
			name = Uri.decode(name);
		}
		catch (RuntimeException ignored)
		{
		}
		if (name == null)
			name = "";
		String lower = name.toLowerCase(Locale.ROOT);
		if (lower.endsWith(".rdp"))
			name = name.substring(0, name.length() - 4);
		else if (lower.endsWith(".rdpw"))
			name = name.substring(0, name.length() - 5);
		return name;
	}

	private InputStream openRdpStream(Uri uri) throws IOException
	{
		String scheme = uri.getScheme();
		if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
		{
			HttpURLConnection connection =
			    (HttpURLConnection)new URL(uri.toString()).openConnection();
			connection.setConnectTimeout(15000);
			connection.setReadTimeout(15000);
			connection.setInstanceFollowRedirects(true);
			int code = connection.getResponseCode();
			if (code < 200 || code >= 300)
			{
				connection.disconnect();
				throw new IOException("HTTP " + code + " while fetching RDP file");
			}
			return connection.getInputStream();
		}
		if (scheme == null || scheme.isEmpty())
			return new FileInputStream(new File(uri.toString()));
		InputStream in = getApplication().getContentResolver().openInputStream(uri);
		if (in == null)
			throw new IOException("Unable to open " + uri);
		return in;
	}

	public void saveBookmark(SharedPreferences prefs)
	{
		BookmarkBase bookmark = getBookmark();
		if (bookmark == null)
			return;

		try
		{
			executor.execute(() -> {
				try
				{
					bookmark.readFromSharedPreferences(prefs);

					if (bookmark.getType() == BookmarkBase.TYPE_MANUAL)
					{
						if (bookmark.getId() > 0)
						{
							if (!manualBookmarkGateway.update(bookmark))
							{
								// Row was removed while editing; re-insert as a new bookmark.
								bookmark.setId(0);
								manualBookmarkGateway.insert(bookmark);
							}
						}
						else
						{
							manualBookmarkGateway.insert(bookmark);
						}
					}
					saveCompleteEvent.postValue(true);
				}
				catch (RuntimeException e)
				{
					Log.e(TAG, "Failed to save bookmark", e);
					saveCompleteEvent.postValue(false);
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			saveCompleteEvent.setValue(false);
		}
	}

	@Override protected void onCleared()
	{
		executor.shutdown(); // let an already queued save finish
		super.onCleared();
	}
}