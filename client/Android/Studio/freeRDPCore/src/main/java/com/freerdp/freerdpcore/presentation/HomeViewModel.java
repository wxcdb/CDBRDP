/*
   HomeViewModel for HomeActivity

   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.app.Application;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.freerdp.freerdpcore.data.AppDatabase;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.services.ManualBookmarkGateway;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public class HomeViewModel extends AndroidViewModel
{
	private static final String TAG = "HomeViewModel";
	private final MutableLiveData<List<BookmarkBase>> bookmarks =
	    new MutableLiveData<>(Collections.emptyList());
	private volatile String currentQuery = "";
	private volatile long requestSeq = 0;
	private final ExecutorService executor = Executors.newSingleThreadExecutor();

	private final ManualBookmarkGateway manualBookmarkGateway;

	public HomeViewModel(@NonNull Application application)
	{
		super(application);
		manualBookmarkGateway =
		    new ManualBookmarkGateway(AppDatabase.getInstance(application).bookmarkDao());
	}

	public LiveData<List<BookmarkBase>> getBookmarks()
	{
		return bookmarks;
	}

	public String getCurrentQuery()
	{
		return currentQuery;
	}

	public void loadBookmarks(String query)
	{
		final String q = query != null ? query.trim() : "";
		currentQuery = q;
		final long seq = ++requestSeq;
		try
		{
			executor.execute(() -> {
				List<BookmarkBase> result = new ArrayList<>();
				try
				{
					if (!q.isEmpty())
					{
						BookmarkBase qcBm = new BookmarkBase();
						qcBm.setType(BookmarkBase.TYPE_QUICKCONNECT);
						qcBm.setLabel(q);
						qcBm.setHostname(q);
						qcBm.setDirectConnect(true);
						result.add(qcBm);
						result.addAll(manualBookmarkGateway.findByLabelOrHostnameLike(q));
					}
					else
					{
						result.addAll(manualBookmarkGateway.findAll());
					}
				}
				catch (RuntimeException e)
				{
					Log.e(TAG, "Failed to load bookmarks", e);
				}
				if (seq == requestSeq)
					bookmarks.postValue(result);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	public void deleteBookmark(long id)
	{
		final long seq = ++requestSeq;
		final String q = currentQuery;
		try
		{
			executor.execute(() -> {
				try
				{
					manualBookmarkGateway.delete(id);
				}
				catch (RuntimeException e)
				{
					Log.e(TAG, "Failed to delete bookmark", e);
				}
				// Reload directly on the same worker instead of re-enqueueing a task.
				List<BookmarkBase> result = new ArrayList<>();
				try
				{
					if (!q.isEmpty())
					{
						BookmarkBase qcBm = new BookmarkBase();
						qcBm.setType(BookmarkBase.TYPE_QUICKCONNECT);
						qcBm.setLabel(q);
						qcBm.setHostname(q);
						qcBm.setDirectConnect(true);
						result.add(qcBm);
						result.addAll(manualBookmarkGateway.findByLabelOrHostnameLike(q));
					}
					else
					{
						result.addAll(manualBookmarkGateway.findAll());
					}
				}
				catch (RuntimeException e)
				{
					Log.e(TAG, "Failed to reload bookmarks", e);
				}
				if (seq == requestSeq)
					bookmarks.postValue(result);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	@Override protected void onCleared()
	{
		executor.shutdown();
		super.onCleared();
	}
}