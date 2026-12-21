/*
   Android Clipboard Manager Proxy

   Copyright 2013 Thincast Technologies GmbH
   Copyright 2013 Martin Fleisz <martin.fleisz@thincast.com>
   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
 */

package com.freerdp.freerdpcore.utils;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.text.Spanned;
import android.text.style.CharacterStyle;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public abstract class ClipboardManagerProxy
{
	public static ClipboardManagerProxy getClipboardManager(Context ctx)
	{
		return new HCClipboardManager(ctx);
	}

	public abstract void setClipboardData(String data);

	public abstract void setClipboardHtml(String text, String html);

	public abstract void setClipboardImage(byte[] pngData);

	public abstract void addClipboardChangedListener(OnClipboardChangedListener listener);

	public abstract void removeClipboardboardChangedListener(OnClipboardChangedListener listener);

	public abstract void getPrimaryClipManually();

	public interface OnClipboardChangedListener
	{
		void onClipboardChanged(String data);

		void onClipboardHtmlChanged(String text, String html);

		void onClipboardImageChanged(byte[] data, String mimeType);
	}

	private static class HCClipboardManager
	    extends ClipboardManagerProxy implements ClipboardManager.OnPrimaryClipChangedListener
	{
		// 剪贴板图片可能是一张几 MB 的截图。原来在 onPrimaryClipChanged（主线程）里
		// 直接读到内存，粘贴时 UI 会卡住几百毫秒，还要额外复制一份 toByteArray()。
		// 这里改成单线程后台读取：剪贴板事件本身只做一次类型判断就返回。
		private static final ExecutorService CLIPBOARD_IO = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "clipboard-image-reader");
			t.setDaemon(true);
			return t;
		});
		// 超过这个大小的图片不转发：避免一次粘贴把进程内存打爆（正常截图远小于此）
		private static final int MAX_IMAGE_BYTES = 64 * 1024 * 1024;

		private final Context mContext;
		private final ClipboardManager mClipboardManager;
		private volatile OnClipboardChangedListener mListener;
		private final String mLabel = "rdp-clipboard-" + System.identityHashCode(this);

		public HCClipboardManager(Context ctx)
		{
			// Never hold an Activity here: the clipboard manager may outlive it.
			mContext = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
			mClipboardManager = (ClipboardManager)mContext.getSystemService(Context.CLIPBOARD_SERVICE);
		}

		@Override public void setClipboardData(String data)
		{
			if (mClipboardManager == null)
				return;
			try
			{
				mClipboardManager.setPrimaryClip(
				    ClipData.newPlainText(mLabel, data == null ? "" : data));
			}
			catch (RuntimeException ignored)
			{
				// clipboard service unavailable / background restriction
			}
		}

		@Override public void setClipboardHtml(String text, String html)
		{
			if (mClipboardManager == null)
				return;
			try
			{
				mClipboardManager.setPrimaryClip(
				    ClipData.newHtmlText(mLabel, text == null ? "" : text, html));
			}
			catch (RuntimeException ignored)
			{
			}
		}

		@Override public void setClipboardImage(byte[] pngData)
		{
			if (mClipboardManager == null || pngData == null)
				return;
			try
			{
				ClipboardImageProvider.setImageData(pngData);
				ClipData clip = new ClipData(mLabel, new String[] { "image/png" },
				                             new ClipData.Item(ClipboardImageProvider.CONTENT_URI));
				mClipboardManager.setPrimaryClip(clip);
			}
			catch (RuntimeException ignored)
			{
			}
		}

		@Override public void onPrimaryClipChanged()
		{
			try
			{
				handlePrimaryClipChanged();
			}
			catch (RuntimeException ignored)
			{
				// SecurityException / provider failure must not crash the session
			}
		}

		private void handlePrimaryClipChanged()
		{
			if (mClipboardManager == null)
				return;
			ClipData clip = mClipboardManager.getPrimaryClip();
			if (clip == null || clip.getItemCount() == 0)
				return;

			// a clip this session wrote came from the server, do not announce it back
			final ClipDescription description = clip.getDescription();
			if (description != null && mLabel.contentEquals(String.valueOf(description.getLabel())))
				return;

			ClipData.Item item = clip.getItemAt(0);
			if (item == null)
				return;

			CharSequence cs = item.getText();
			if (cs != null)
			{
				final OnClipboardChangedListener listener = mListener;
				if (listener == null)
					return;
				final String html = getHtml(item, cs);
				if (html != null)
					listener.onClipboardHtmlChanged(cs.toString(), html);
				else
					listener.onClipboardChanged(cs.toString());
				return;
			}

			Uri uri = item.getUri();
			if (uri != null)
			{
				final String mimeType = mContext.getContentResolver().getType(uri);
				if (mimeType != null && mimeType.startsWith("image/"))
				{
					final Uri imageUri = uri;
					final Context appContext = mContext;
					final OnClipboardChangedListener listener = mListener;
					if (listener != null)
					{
						try
						{
							CLIPBOARD_IO.execute(() -> {
								byte[] data = readImage(appContext, imageUri);
								// 读的过程中监听器可能已被移除（会话退出），此时丢弃结果
								if (data != null && mListener == listener)
									listener.onClipboardImageChanged(data, mimeType);
							});
						}
						catch (RuntimeException ignored)
						{
						}
					}
				}
			}
		}

		// 后台线程读取图片字节；优先按 provider 声明的长度一次性分配，避免扩容复制。
		private static byte[] readImage(Context ctx, Uri uri)
		{
			int initial = 8192;
			try (AssetFileDescriptor afd = ctx.getContentResolver().openAssetFileDescriptor(uri, "r"))
			{
				if (afd != null)
				{
					final long len = afd.getLength();
					if (len > MAX_IMAGE_BYTES)
						return null;
					if (len > 0 && len < 1024 * 1024)
						initial = (int)len;
				}
			}
			catch (Exception ignored)
			{
				// provider 不支持 fd，退回流式读取
			}

			try (InputStream is = ctx.getContentResolver().openInputStream(uri))
			{
				if (is == null)
					return null;
				ByteArrayOutputStream baos = new ByteArrayOutputStream(initial);
				byte[] buf = new byte[16384];
				int n;
				int total = 0;
				while ((n = is.read(buf)) != -1)
				{
					total += n;
					if (total > MAX_IMAGE_BYTES)
						return null;
					baos.write(buf, 0, n);
				}
				return baos.toByteArray();
			}
			catch (Exception e)
			{
				// 图片不可访问 / 读取被取消：当作没有剪贴板图片
				return null;
			}
		}

		// styled text without an HTML part keeps its formatting as HTML
		private String getHtml(ClipData.Item item, CharSequence text)
		{
			final String html = item.getHtmlText();
			if (html != null || !(text instanceof Spanned))
				return html;
			final Spanned spanned = (Spanned)text;
			if (spanned.getSpans(0, spanned.length(), CharacterStyle.class).length == 0)
				return null;
			return item.coerceToHtmlText(mContext);
		}

		@Override public void addClipboardChangedListener(OnClipboardChangedListener listener)
		{
			mListener = listener;
			mClipboardManager.addPrimaryClipChangedListener(this);
		}

		@Override
		public void removeClipboardboardChangedListener(OnClipboardChangedListener listener)
		{
			mListener = null;
			mClipboardManager.removePrimaryClipChangedListener(this);
		}

		@Override public void getPrimaryClipManually()
		{
			onPrimaryClipChanged();
		}
	}
}
