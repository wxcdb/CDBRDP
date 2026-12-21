/*
   Device detail screen (card style)

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
*/

package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.data.AppDatabase;
import com.freerdp.freerdpcore.databinding.ActivityDeviceDetailBinding;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.services.ManualBookmarkGateway;
import com.freerdp.freerdpcore.services.SessionRequestHandlerActivity;
import com.freerdp.freerdpcore.utils.RDPFileHelper;
import com.freerdp.freerdpcore.utils.SessionCoverStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class DeviceDetailActivity extends CdbBaseActivity
{
	public static final String EXTRA_BOOKMARK_ID = "bookmark_id";
	public static final String EXTRA_CONNECTION_REFERENCE = "connection_reference";
	public static final String EXTRA_LABEL = "label";
	public static final String EXTRA_HOSTNAME = "hostname";

	private ActivityDeviceDetailBinding binding;
	private ManualBookmarkGateway gateway;
	private BookmarkBase bookmark;
	private long bookmarkId;
	private String refStr;
	private boolean deleting = false;

	@Override protected void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		binding = ActivityDeviceDetailBinding.inflate(getLayoutInflater());
		setContentView(binding.getRoot());

		gateway = new ManualBookmarkGateway(AppDatabase.getInstance(this).bookmarkDao());
		bookmarkId = getIntent().getLongExtra(EXTRA_BOOKMARK_ID, -1);
		refStr = getIntent().getStringExtra(EXTRA_CONNECTION_REFERENCE);

		String label = getIntent().getStringExtra(EXTRA_LABEL);
		String hostname = getIntent().getStringExtra(EXTRA_HOSTNAME);
		binding.titleText.setText(label != null ? label : "");
		binding.addressValue.setText(hostname != null ? hostname : "");
		binding.usernameValue.setText("—");
		binding.resolutionValue.setText("—");

		binding.backButton.setOnClickListener(v -> finish());
		binding.hero.setOnClickListener(v -> connect());
		binding.actionMore.setOnClickListener(this::showMoreMenu);

		binding.actionEdit.setOnClickListener(v -> openEditor(null));
		binding.actionScreen.setOnClickListener(v -> openEditor("screen"));
		binding.actionPerformance.setOnClickListener(v -> openEditor("performance"));
		binding.quickShortcut.setOnClickListener(v -> addToDesktop());
		binding.deleteDevice.setOnClickListener(v -> confirmDelete());

	}

	@Override protected void onResume()
	{
		super.onResume();
		// 编辑页可能改过名称 / 地址 / 分辨率，回到这里要重新读一次
		loadBookmark();
	}

	private void loadBookmark()
	{
		if (bookmarkId < 0)
			return;
		final long id = bookmarkId;
		new Thread(() -> {
			final BookmarkBase loaded;
			try
			{
				loaded = gateway.findById(id);
			}
			catch (RuntimeException e)
			{
				Log.e(TAG, "Failed to load bookmark", e);
				return;
			}
			runOnUiThread(() -> {
				if (isFinishing() || isDestroyed())
					return;
				bindBookmark(loaded);
			});
		}).start();
	}

	private static final String TAG = "DeviceDetailActivity";

	private void bindBookmark(BookmarkBase loaded)
	{
		if (loaded == null || binding == null)
			return;
		bookmark = loaded;
		refStr = ConnectionReference.getBookmarkReference(loaded.getId());

		binding.titleText.setText(loaded.getLabel());
		String host = loaded.getHostname() != null ? loaded.getHostname() : "";
		if (host.startsWith("[") && host.endsWith("]"))
			host = host.substring(1, host.length() - 1);
		if (loaded.getPort() > 0 && loaded.getPort() != 3389)
		{
			host = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
			host = host + ":" + loaded.getPort();
		}
		binding.addressValue.setText(host);

		String user = loaded.getUsername();
		binding.usernameValue.setText(user != null && !user.isEmpty() ? user : "—");

		int w = loaded.getActiveScreenSettings().getWidth();
		int h = loaded.getActiveScreenSettings().getHeight();
		binding.resolutionValue.setText(w > 0 && h > 0 ? (w + " × " + h)
		                                                : getString(R.string.cdb_resolution_auto));
		int colors = loaded.getActiveScreenSettings().getColors();
		binding.colorDepthValue.setText(colors > 0 ? (colors + " 位") : "32 位");

		int variant = (int)(Math.abs(loaded.getId()) % 4);
		int bg;
		switch (variant)
		{
			case 0:
				bg = R.drawable.cdb_thumb_purple;
				break;
			case 1:
				bg = R.drawable.cdb_thumb_teal;
				break;
			case 3:
				bg = R.drawable.cdb_thumb_sunset;
				break;
			default:
				bg = R.drawable.cdb_thumb_blue;
				break;
		}
		binding.hero.setBackgroundResource(bg);
		SessionCoverStore.bind(binding.heroCover, binding.heroGrid, binding.heroMonitor,
		                       SessionCoverStore.load(this, loaded.getId()));
	}

	private void connect()
	{
		if (refStr == null || refStr.isEmpty())
			return;
		Intent result = new Intent();
		result.putExtra(EXTRA_CONNECTION_REFERENCE, refStr);
		setResult(Activity.RESULT_OK, result);
		finish();
	}

	private void showMoreMenu(View anchor)
	{
		PopupMenu popup = new PopupMenu(this, anchor);
		popup.inflate(R.menu.cdb_device_menu);
		popup.getMenu().findItem(R.id.cdb_menu_connect).setVisible(false);
		popup.setOnMenuItemClickListener(item -> {
			int id = item.getItemId();
			if (id == R.id.cdb_menu_edit)
			{
				openEditor(null);
				return true;
			}
			else if (id == R.id.cdb_menu_credentials)
			{
				openEditor("credentials");
				return true;
			}
			else if (id == R.id.cdb_menu_advanced)
			{
				openEditor("advanced");
				return true;
			}
			else if (id == R.id.cdb_menu_shortcut)
			{
				addToDesktop();
				return true;
			}
			else if (id == R.id.cdb_menu_copy_address)
			{
				copyAddress();
				return true;
			}
			else if (id == R.id.cdb_menu_export)
			{
				if (bookmark != null)
					shareRdpFile(bookmark);
				return true;
			}
			else if (id == R.id.cdb_menu_delete)
			{
				confirmDelete();
				return true;
			}
			return false;
		});
		popup.show();
	}

	/** page 为空进设备主设置，否则直接落到对应子页。 */
	private void openEditor(String page)
	{
		if (refStr == null || refStr.isEmpty())
			return;
		Intent intent = new Intent(this, BookmarkActivity.class);
		Bundle bundle = new Bundle();
		bundle.putString(BookmarkActivity.PARAM_CONNECTION_REFERENCE, refStr);
		if (page != null)
			bundle.putString(BookmarkActivity.EXTRA_START_PAGE, page);
		intent.putExtras(bundle);
		startActivity(intent);
	}

	private void copyAddress()
	{
		CharSequence address = binding.addressValue.getText();
		if (address == null || address.length() == 0)
			return;

		ClipboardManager clipboard = (ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
		if (clipboard == null)
			return;
		clipboard.setPrimaryClip(ClipData.newPlainText("RDP", address));
		Toast.makeText(this, R.string.cdb_copied, Toast.LENGTH_SHORT).show();
	}

	/**
	 * 把当前设备钉到桌面。这就是原来的“快速启动 / 添加应用”唯一能落地的形态：
	 * 应用本身没有远端应用列表，但可以给这台设备建一个直连快捷方式。
	 */
	private void addToDesktop()
	{
		if (bookmark == null || refStr == null || refStr.isEmpty())
		{
			Toast.makeText(this, R.string.cdb_shortcut_unsupported, Toast.LENGTH_SHORT).show();
			return;
		}

		if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this))
		{
			Toast.makeText(this, R.string.cdb_shortcut_unsupported, Toast.LENGTH_LONG).show();
			return;
		}

		Intent shortcutIntent = new Intent(Intent.ACTION_VIEW);
		shortcutIntent.setClassName(this, SessionRequestHandlerActivity.class.getName());
		shortcutIntent.setData(Uri.parse(refStr));

		String label = bookmark.getLabel();
		if (label == null || label.trim().isEmpty())
			label = refStr;
		try
		{
			ShortcutInfoCompat info =
			    new ShortcutInfoCompat.Builder(this, "detail_" + (refStr.hashCode() & 0x7fffffff))
			        .setShortLabel(label)
			        .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
			        .setIntent(shortcutIntent)
			        .build();

			ShortcutManagerCompat.requestPinShortcut(this, info, null);
			Toast.makeText(this, R.string.cdb_shortcut_added, Toast.LENGTH_SHORT).show();
		}
		catch (RuntimeException e)
		{
			Log.e(TAG, "Failed to add shortcut", e);
			Toast.makeText(this, R.string.cdb_shortcut_unsupported, Toast.LENGTH_SHORT).show();
		}
	}

	private void confirmDelete()
	{
		if (deleting)
			return;
		new AlertDialog.Builder(this)
		    .setMessage(R.string.cdb_delete_confirm)
		    .setPositiveButton(R.string.cdb_confirm, (d, w) -> deleteBookmark())
		    .setNegativeButton(R.string.cdb_cancel, null)
		    .show();
	}

	private void deleteBookmark()
	{
		if (deleting)
			return;
		deleting = true;
		final long id = bookmarkId;
		new Thread(() -> {
			try
			{
				gateway.delete(id);
				SessionCoverStore.delete(getApplicationContext(), id);
				runOnUiThread(() -> {
					if (isFinishing() || isDestroyed())
						return;
					setResult(Activity.RESULT_OK, new Intent());
					finish();
				});
			}
			catch (RuntimeException e)
			{
				Log.e(TAG, "Failed to delete bookmark", e);
				runOnUiThread(() -> {
					deleting = false;
					if (!isFinishing() && !isDestroyed())
						Toast.makeText(this, R.string.cdb_delete_failed, Toast.LENGTH_SHORT).show();
				});
			}
		}).start();
	}

	private void shareRdpFile(BookmarkBase bm)
	{
		String rawName = bm.getLabel() != null ? bm.getLabel() : "";
		String filename = rawName.replaceAll("[^\\w. -]", "_") + ".rdp";
		File file = new File(getCacheDir(), filename);
		try (FileOutputStream out = new FileOutputStream(file))
		{
			out.write(RDPFileHelper.toRdpString(bm).getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException e)
		{
			Toast.makeText(this, R.string.export_failed, Toast.LENGTH_SHORT).show();
			return;
		}
		Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
		Intent share = new Intent(Intent.ACTION_SEND);
		share.setType("application/x-rdp");
		share.putExtra(Intent.EXTRA_STREAM, uri);
		share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		startActivity(Intent.createChooser(share, rawName));
	}
}
