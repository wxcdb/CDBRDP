/*
   Adapter for the card style device list

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.utils;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.databinding.ItemDeviceCardBinding;
import com.freerdp.freerdpcore.domain.BookmarkBase;

import java.util.ArrayList;
import java.util.List;

public class HomeAdapter extends RecyclerView.Adapter<HomeAdapter.DeviceHolder>
{
	public interface Callbacks
	{
		void onDeviceClick(BookmarkBase bookmark);
		void onDeviceConnect(BookmarkBase bookmark);
		void onDeviceMore(View anchor, BookmarkBase bookmark);
	}

	private final List<BookmarkBase> devices = new ArrayList<>();
	private Callbacks callbacks;

	public void setCallbacks(Callbacks callbacks)
	{
		this.callbacks = callbacks;
	}

	public void setDevices(List<BookmarkBase> newDevices)
	{
		devices.clear();
		if (newDevices != null)
			devices.addAll(newDevices);
		notifyDataSetChanged();
	}

	@NonNull @Override
	public DeviceHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType)
	{
		LayoutInflater inflater = LayoutInflater.from(parent.getContext());
		return new DeviceHolder(ItemDeviceCardBinding.inflate(inflater, parent, false));
	}

	@Override public void onBindViewHolder(@NonNull DeviceHolder h, int position)
	{
		BookmarkBase bookmark = devices.get(position);
		ItemDeviceCardBinding b = h.binding;
		Context context = b.getRoot().getContext();

		b.deviceName.setText(displayName(bookmark));
		boolean quick = bookmark.getType() == BookmarkBase.TYPE_QUICKCONNECT;
		b.statusBadge.setText(quick ? R.string.cdb_badge_quick_short : R.string.cdb_badge_ready);
		b.deviceHost.setText(context.getString(
		    R.string.cdb_home_card_subtitle, hostWithPort(bookmark),
		    context.getString(quick ? R.string.cdb_badge_quick_short : R.string.cdb_badge_rdp)));

		SessionCoverStore.bind(b.thumbCover, null, b.thumbIcon,
		                       SessionCoverStore.load(context, bookmark.getId()));

		b.thumbFrame.setOnClickListener(v -> {
			if (callbacks != null)
				callbacks.onDeviceConnect(bookmark);
		});
		b.infoArea.setOnClickListener(v -> {
			if (callbacks != null)
				callbacks.onDeviceClick(bookmark);
		});
	}

	private static String displayName(BookmarkBase bookmark)
	{
		String name = bookmark.getLabel();
		if (name == null || name.isEmpty())
			name = bookmark.getHostname();
		return name != null ? name : "";
	}

	private static String hostWithPort(BookmarkBase bookmark)
	{
		String host = bookmark.getHostname();
		if (host == null)
			host = "";
		int port = bookmark.getPort();
		if (port > 0 && port != 3389)
			host = host + ":" + port;
		return host;
	}

	@Override public int getItemCount()
	{
		return devices.size();
	}

	static class DeviceHolder extends RecyclerView.ViewHolder
	{
		final ItemDeviceCardBinding binding;

		DeviceHolder(ItemDeviceCardBinding binding)
		{
			super(binding.getRoot());
			this.binding = binding;
		}
	}
}