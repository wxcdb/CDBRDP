/*
   Main/Home Activity (card style)

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz
   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.presentation;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.databinding.HomeBinding;
import com.freerdp.freerdpcore.domain.BookmarkBase;
import com.freerdp.freerdpcore.domain.ConnectionReference;
import com.freerdp.freerdpcore.services.SessionRequestHandlerActivity;
import com.freerdp.freerdpcore.utils.HomeAdapter;
import com.freerdp.freerdpcore.utils.RDPFileHelper;
import com.freerdp.freerdpcore.utils.SessionCoverStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class HomeActivity extends CdbBaseActivity
{
	private static final String PARAM_SEARCH_QUERY = "search_query";
	private static final String PARAM_SEARCH_VISIBLE = "search_visible";

	private HomeBinding binding;
	private HomeViewModel viewModel;
	private HomeAdapter adapter;
	private ExternalDisplayManager externalDisplayManager;

	private List<BookmarkBase> bookmarks = new ArrayList<>();
	private boolean searchVisible = false;
	private boolean sectionCollapsed = false;

	private ActivityResultLauncher<Intent> detailLauncher;
	private ActivityResultLauncher<Intent> addLauncher;

	@Override public void onCreate(Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);
		binding = HomeBinding.inflate(getLayoutInflater());
		setContentView(binding.getRoot());

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
		    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
		        PackageManager.PERMISSION_GRANTED)
		{
			requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 0);
		}

		externalDisplayManager = new ExternalDisplayManager(this);

		detailLauncher = registerForActivityResult(
		    new ActivityResultContracts.StartActivityForResult(), result -> {
			    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null)
			    {
				    String ref = result.getData().getStringExtra(
				        DeviceDetailActivity.EXTRA_CONNECTION_REFERENCE);
				    if (ref != null && !ref.isEmpty())
				    {
					    clearSearch();
					    externalDisplayManager.launchSessionWithDisplayPicker(ref);
				    }
			    }
		    });

		addLauncher = registerForActivityResult(
		    new ActivityResultContracts.StartActivityForResult(), result -> {
			    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null)
			    {
				    String ref = result.getData().getStringExtra(
				        DeviceDetailActivity.EXTRA_CONNECTION_REFERENCE);
				    if (ref != null && !ref.isEmpty())
					    externalDisplayManager.launchSessionWithDisplayPicker(ref);
			    }
		    });

		if (savedInstanceState == null)
		{
			handleViewIntent();
		}
		else
		{
			searchVisible = savedInstanceState.getBoolean(PARAM_SEARCH_VISIBLE, false);
			binding.searchContainer.setVisibility(searchVisible ? View.VISIBLE : View.GONE);
		}

		viewModel = new ViewModelProvider(this).get(HomeViewModel.class);

		adapter = new HomeAdapter();
		adapter.setCallbacks(new HomeAdapter.Callbacks() {
			@Override public void onDeviceClick(BookmarkBase bookmark)
			{
				if (bookmark.getType() == BookmarkBase.TYPE_QUICKCONNECT)
				{
					// 搜索框里直接输入的地址：没有书签，按主机名直接连
					externalDisplayManager.launchSessionWithDisplayPicker(
					    ConnectionReference.getHostnameReference(bookmark.getHostname()));
					return;
				}
				openDetail(bookmark);
			}

			@Override public void onDeviceConnect(BookmarkBase bookmark)
			{
				if (bookmark.getType() == BookmarkBase.TYPE_QUICKCONNECT)
				{
					externalDisplayManager.launchSessionWithDisplayPicker(
					    ConnectionReference.getHostnameReference(bookmark.getHostname()));
					return;
				}
				externalDisplayManager.launchSessionWithDisplayPicker(
				    ConnectionReference.getBookmarkReference(bookmark.getId()));
			}

			@Override public void onDeviceMore(View anchor, BookmarkBase bookmark)
			{
				showDeviceMenu(anchor, bookmark);
			}
		});

		binding.recyclerViewBookmarks.setLayoutManager(new LinearLayoutManager(this));
		binding.recyclerViewBookmarks.setAdapter(adapter);

		viewModel.getBookmarks().observe(this, list -> {
			bookmarks = list != null ? list : new ArrayList<>();
			scheduleRebuild();
		});

		if (savedInstanceState != null)
		{
			String query = savedInstanceState.getString(PARAM_SEARCH_QUERY);
			if (query != null && !query.isEmpty() && viewModel.getCurrentQuery().isEmpty())
				viewModel.loadBookmarks(query);
		}

		setupHeader();
		setupBottomNav();

		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override public void handleOnBackPressed()
			{
				if (searchVisible)
				{
					clearSearch();
					return;
				}
				if (ApplicationSettingsActivity.getAskOnExit(HomeActivity.this))
				{
					new AlertDialog.Builder(HomeActivity.this)
					    .setTitle(R.string.dlg_title_exit)
					    .setMessage(R.string.dlg_msg_exit)
					    .setPositiveButton(R.string.yes, (dialog, which) -> finish())
					    .setNegativeButton(R.string.no, (dialog, which) -> dialog.dismiss())
					    .show();
				}
				else
				{
					finish();
				}
			}
		});
	}

	private void handleViewIntent()
	{
		Intent caller = getIntent();
		Uri callParameter = caller.getData();
		if (!Intent.ACTION_VIEW.equals(caller.getAction()) || callParameter == null)
			return;

		String scheme = callParameter.getScheme();
		if ("rdp".equalsIgnoreCase(scheme))
		{
			// rdp://host[:port] 直连；不再误当成 RDP 文件去读取
			String host = callParameter.getHost();
			if (host == null || host.isEmpty())
				host = callParameter.getAuthority();
			if (host == null || host.isEmpty())
				return;
			host = ConnectionReference.getHostWithoutPort(host);
			if (host.isEmpty())
				return;
			int port = callParameter.getPort();
			String target = host;
			if (host.contains(":") && !host.startsWith("["))
				target = "[" + host + "]";
			if (port > 0 && port <= 65535)
				target = target + ":" + port;
			externalDisplayManager.launchSessionWithDisplayPicker(
			    ConnectionReference.getHostnameReference(target));
			return;
		}

		String refStr = ConnectionReference.getFileReference(callParameter.toString());
		Intent bookmarkIntent = new Intent(this, BookmarkActivity.class);
		Bundle bundle = new Bundle();
		bundle.putString(BookmarkActivity.PARAM_CONNECTION_REFERENCE, refStr);
		bookmarkIntent.putExtras(bundle);
		if ((caller.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
			bookmarkIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		if (caller.getClipData() != null)
			bookmarkIntent.setClipData(caller.getClipData());
		startActivity(bookmarkIntent);
	}

	private void setupHeader()
	{
		binding.searchButton.setOnClickListener(v -> toggleSearch());
		binding.addButton.setOnClickListener(
		    v -> addLauncher.launch(new Intent(this, NewDeviceActivity.class)));
		binding.sectionHeader.setOnClickListener(v -> {
			sectionCollapsed = !sectionCollapsed;
			scheduleRebuild();
		});

		binding.searchInput.addTextChangedListener(new TextWatcher() {
			@Override public void beforeTextChanged(CharSequence s, int start, int count, int after)
			{
			}

			@Override
			public void onTextChanged(CharSequence s, int start, int before, int count)
			{
			}

			@Override public void afterTextChanged(Editable s)
			{
				viewModel.loadBookmarks(s.toString().trim());
			}
		});

		binding.emptyAddButton.setOnClickListener(
		    v -> addLauncher.launch(new Intent(this, NewDeviceActivity.class)));
	}

	private void toggleSearch()
	{
		searchVisible = !searchVisible;
		binding.searchContainer.setVisibility(searchVisible ? View.VISIBLE : View.GONE);
		if (searchVisible)
		{
			binding.searchInput.requestFocus();
			showKeyboard(binding.searchInput);
		}
		else
		{
			clearSearch();
		}
		scheduleRebuild();
	}

	private void showKeyboard(View view)
	{
		android.view.inputmethod.InputMethodManager imm =
		    (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
		if (imm != null)
			imm.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
	}

	private void clearSearch()
	{
		searchVisible = false;
		binding.searchInput.setText("");
		binding.searchContainer.setVisibility(View.GONE);
		viewModel.loadBookmarks("");
		scheduleRebuild();
	}

	private void setupBottomNav()
	{
		// 我的设备 / 添加设备 / 设置：设备回到列表顶部，添加设备直接新建，
		// 设置进入设置页
		binding.navDevices.setOnClickListener(v -> {
			if (adapter != null && adapter.getItemCount() > 0)
				binding.recyclerViewBookmarks.smoothScrollToPosition(0);
		});
		binding.navCloud.setOnClickListener(
		    v -> addLauncher.launch(new Intent(this, NewDeviceActivity.class)));
		binding.navSettings.setOnClickListener(
		    v -> startActivity(new Intent(this, AdvancedSettingsActivity.class)));
	}

	// 数据变化后合并到下一帧统一重建，避免同一轮里连做两遍列表更新。
	private boolean rebuildScheduled = false;

	private void scheduleRebuild()
	{
		if (rebuildScheduled)
			return;
		rebuildScheduled = true;
		binding.recyclerViewBookmarks.post(() -> {
			rebuildScheduled = false;
			if (!isFinishing() && !isDestroyed() && binding != null)
				buildRows();
		});
	}

	private void buildRows()
	{
		List<BookmarkBase> devices = new ArrayList<>();
		for (BookmarkBase b : bookmarks)
		{
			// 手动添加的设备；搜索框里直接输入地址时会产生一条 TYPE_QUICKCONNECT
			// 的临时项，同样作为设备展示，点一下就直接连。
			if (b.getType() == BookmarkBase.TYPE_MANUAL ||
			    (b.getType() == BookmarkBase.TYPE_QUICKCONNECT && b.isDirectConnect()))
				devices.add(b);
		}

		int total = devices.size();
		boolean empty = devices.isEmpty();
		boolean collapsed = sectionCollapsed && !searchVisible && !empty;

		adapter.setDevices(collapsed ? new ArrayList<>() : devices);
		binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
		binding.sectionHeader.setVisibility(empty ? View.GONE : View.VISIBLE);
		binding.sectionCount.setText(String.valueOf(total));
		binding.sectionChevron.setRotation(collapsed ? 90f : -90f);
		binding.headerSubtitle.setText(
		    empty ? getString(R.string.cdb_home_summary_empty)
		          : getString(R.string.cdb_home_summary, total));
	}

	private void openDetail(BookmarkBase bookmark)
	{
		Intent intent = new Intent(this, DeviceDetailActivity.class);
		intent.putExtra(DeviceDetailActivity.EXTRA_BOOKMARK_ID, bookmark.getId());
		intent.putExtra(DeviceDetailActivity.EXTRA_CONNECTION_REFERENCE,
		                ConnectionReference.getBookmarkReference(bookmark.getId()));
		intent.putExtra(DeviceDetailActivity.EXTRA_LABEL, bookmark.getLabel());
		intent.putExtra(DeviceDetailActivity.EXTRA_HOSTNAME, bookmark.getHostname());
		detailLauncher.launch(intent);
	}

	private void showDeviceMenu(View anchor, BookmarkBase bookmark)
	{
		PopupMenu popup = new PopupMenu(this, anchor);
		popup.inflate(R.menu.cdb_device_menu);
		popup.setOnMenuItemClickListener(item -> {
			int id = item.getItemId();
			if (id == R.id.cdb_menu_connect)
			{
				openDetail(bookmark);
				return true;
			}
			else if (id == R.id.cdb_menu_edit)
			{
				openEditor(bookmark, null);
				return true;
			}
			else if (id == R.id.cdb_menu_credentials)
			{
				openEditor(bookmark, "credentials");
				return true;
			}
			else if (id == R.id.cdb_menu_advanced)
			{
				openEditor(bookmark, "advanced");
				return true;
			}
			else if (id == R.id.cdb_menu_shortcut)
			{
				addToDesktop(bookmark);
				return true;
			}
			else if (id == R.id.cdb_menu_copy_address)
			{
				copyAddress(bookmark);
				return true;
			}
			else if (id == R.id.cdb_menu_export)
			{
				shareRdpFile(bookmark);
				return true;
			}
			else if (id == R.id.cdb_menu_delete)
			{
				new AlertDialog.Builder(this)
				    .setMessage(R.string.cdb_delete_confirm)
				    .setPositiveButton(R.string.cdb_confirm,
				                       (d, w) -> { SessionCoverStore.delete(HomeActivity.this, bookmark.getId()); viewModel.deleteBookmark(bookmark.getId()); })
				    .setNegativeButton(R.string.cdb_cancel, null)
				    .show();
				return true;
			}
			return false;
		});
		popup.show();
	}

	private void openEditor(BookmarkBase bookmark, String page)
	{
		Intent intent = new Intent(this, BookmarkActivity.class);
		Bundle bundle = new Bundle();
		bundle.putString(BookmarkActivity.PARAM_CONNECTION_REFERENCE,
		                 ConnectionReference.getBookmarkReference(bookmark.getId()));
		if (page != null)
			bundle.putString(BookmarkActivity.EXTRA_START_PAGE, page);
		intent.putExtras(bundle);
		startActivity(intent);
	}

	private void copyAddress(BookmarkBase bookmark)
	{
		String host = bookmark.getHostname();
		if (host == null || host.isEmpty())
			return;
		if (host.startsWith("[") && host.endsWith("]"))
			host = host.substring(1, host.length() - 1);
		if (host.contains(":") && !host.startsWith("["))
			host = "[" + host + "]";
		if (bookmark.getPort() > 0 && bookmark.getPort() != 3389)
			host = host + ":" + bookmark.getPort();

		ClipboardManager clipboard = (ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
		if (clipboard == null)
			return;
		clipboard.setPrimaryClip(ClipData.newPlainText("RDP", host));
		Toast.makeText(this, R.string.cdb_copied, Toast.LENGTH_SHORT).show();
	}

	private void addToDesktop(BookmarkBase bookmark)
	{
		String refStr = ConnectionReference.getBookmarkReference(bookmark.getId());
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
			label = bookmark.getHostname();
		if (label == null || label.trim().isEmpty())
			label = refStr;
		ShortcutInfoCompat info =
		    new ShortcutInfoCompat.Builder(this, "detail_" + Math.abs(refStr.hashCode()))
		        .setShortLabel(label)
		        .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
		        .setIntent(shortcutIntent)
		        .build();

		ShortcutManagerCompat.requestPinShortcut(this, info, null);
		Toast.makeText(this, R.string.cdb_shortcut_added, Toast.LENGTH_SHORT).show();
	}

	private void shareRdpFile(BookmarkBase bookmark)
	{
		String rawName = bookmark.getLabel() != null ? bookmark.getLabel() : "";
		String safeName = rawName.replaceAll("[^\\w. -]", "_");
		String filename = (safeName.isEmpty() ? "device" : safeName) + ".rdp";
		File file = new File(getCacheDir(), filename);
		try (FileOutputStream out = new FileOutputStream(file))
		{
			out.write(RDPFileHelper.toRdpString(bookmark).getBytes(StandardCharsets.UTF_8));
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

	@Override protected void onResume()
	{
		super.onResume();
		viewModel.loadBookmarks(viewModel.getCurrentQuery());
		// 会话结束回到首页时刷新一次封面（文件已在后台更新，内存缓存同时失效）
		if (adapter != null)
			adapter.notifyDataSetChanged();
	}

	@Override protected void onSaveInstanceState(Bundle outState)
	{
		super.onSaveInstanceState(outState);
		outState.putString(PARAM_SEARCH_QUERY, viewModel.getCurrentQuery());
		outState.putBoolean(PARAM_SEARCH_VISIBLE, searchVisible);
	}
}
