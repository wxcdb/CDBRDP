/*
   Add device screen (card style)

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.data.AppDatabase;
import com.freerdp.freerdpcore.databinding.ActivityNewDeviceBinding;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.services.ManualBookmarkGateway;

public class NewDeviceActivity extends CdbBaseActivity
{
	private static final String TAG = "NewDeviceActivity";
	private ActivityNewDeviceBinding binding;
	private boolean saving = false;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		binding = ActivityNewDeviceBinding.inflate(getLayoutInflater());
		setContentView(binding.getRoot());

		binding.closeButton.setOnClickListener(v -> finish());
		binding.saveButton.setOnClickListener(v -> save());
	}

	private void save()
	{
		if (saving)
			return;

		String rawHost = binding.inputHost.getText().toString().trim();
		if (rawHost.isEmpty())
		{
			Toast.makeText(this, R.string.cdb_host_required, Toast.LENGTH_SHORT).show();
			return;
		}

		String label = binding.inputLabel.getText().toString().trim();
		if (label.isEmpty())
			label = rawHost;

		// Validate the target syntax even when the port field has its default value,
		// so malformed inputs such as "host:abc" or "[]" are not silently saved.
		if (rawHost.startsWith("["))
		{
			int end = rawHost.indexOf(']');
			if (end <= 1)
			{
				Toast.makeText(this, R.string.cdb_host_required, Toast.LENGTH_SHORT).show();
				return;
			}
			String rest = rawHost.substring(end + 1);
			if (!rest.isEmpty() &&
			    (rest.length() < 2 || rest.charAt(0) != ':' || !isDigits(rest.substring(1))))
			{
				Toast.makeText(this, R.string.cdb_port_invalid, Toast.LENGTH_SHORT).show();
				return;
			}
		}
		else
		{
			int colon = rawHost.lastIndexOf(':');
			if (colon == 0)
			{
				Toast.makeText(this, R.string.cdb_host_required, Toast.LENGTH_SHORT).show();
				return;
			}
			if (colon > 0 && rawHost.indexOf(':') == colon &&
			    !isDigits(rawHost.substring(colon + 1)))
			{
				Toast.makeText(this, R.string.cdb_port_invalid, Toast.LENGTH_SHORT).show();
				return;
			}
		}

		int port = 3389;
		String portText = binding.inputPort.getText().toString().trim();
		if (!portText.isEmpty())
		{
			try
			{
				port = Integer.parseInt(portText);
			}
			catch (NumberFormatException e)
			{
				Toast.makeText(this, R.string.cdb_port_invalid, Toast.LENGTH_SHORT).show();
				return;
			}
			if (port < 1 || port > 65535)
			{
				Toast.makeText(this, R.string.cdb_port_invalid, Toast.LENGTH_SHORT).show();
				return;
			}
		}
		else
		{
			port = ConnectionReference.getPortFromAddress(rawHost, 3389);
		}
		String host = ConnectionReference.getHostWithoutPort(rawHost);
		if (host.isEmpty() || host.startsWith(":"))
		{
			Toast.makeText(this, R.string.cdb_host_required, Toast.LENGTH_SHORT).show();
			return;
		}

		BookmarkBase bookmark = new BookmarkBase();
		bookmark.setType(BookmarkBase.TYPE_MANUAL);
		bookmark.setLabel(label);
		bookmark.setHostname(host);
		bookmark.setPort(port);
		bookmark.setUsername(binding.inputUsername.getText().toString().trim());
		bookmark.setPassword(binding.inputPassword.getText().toString());

		// 套用「设置 → 新建设备默认值」里的分辨率 / 色深 / H.264
		ApplicationSettingsActivity.applyDefaults(this, bookmark);

		saving = true;
		binding.saveButton.setEnabled(false);
		final Context appContext = getApplicationContext();
		new Thread(() -> {
			try
			{
				ManualBookmarkGateway gateway =
				    new ManualBookmarkGateway(AppDatabase.getInstance(appContext).bookmarkDao());
				long id = gateway.insert(bookmark);
				if (id <= 0)
					throw new IllegalStateException("Insert bookmark failed");
				runOnUiThread(() -> {
					if (isFinishing() || isDestroyed())
						return;
					Intent result = new Intent();
					result.putExtra(DeviceDetailActivity.EXTRA_CONNECTION_REFERENCE,
					                ConnectionReference.getBookmarkReference(id));
					setResult(Activity.RESULT_OK, result);
					finish();
				});
			}
			catch (RuntimeException e)
			{
				Log.e(TAG, "Failed to save new device", e);
				runOnUiThread(() -> {
					if (isDestroyed())
						return;
					saving = false;
					binding.saveButton.setEnabled(true);
					Toast.makeText(NewDeviceActivity.this, R.string.cdb_save_failed,
					               Toast.LENGTH_SHORT)
					    .show();
				});
			}
		}).start();
	}

	private static boolean isDigits(String text)
	{
		if (text == null || text.isEmpty())
			return false;
		for (int i = 0; i < text.length(); i++)
		{
			char c = text.charAt(i);
			if (c < '0' || c > '9')
				return false;
		}
		return true;
	}
}