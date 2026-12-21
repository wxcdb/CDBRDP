/*
   Per-device session cover cache.

   Stores one small JPEG per saved bookmark under filesDir/covers/<id>.jpg.
   The cover is captured automatically after a remote session is connected and
   is shown on the home hero/grid cards and the device detail hero card.
*/

package com.freerdp.freerdpcore.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class SessionCoverStore
{
	private static final String TAG = "SessionCoverStore";
	private static final String COVER_DIR = "covers";
	private static final int MAX_EDGE = 960;
	private static final int JPEG_QUALITY = 82;

	private static final int CACHE_BYTES = (int)Math.min(24L * 1024 * 1024,
	                                                   Math.max(4L * 1024 * 1024,
	                                                            Runtime.getRuntime().maxMemory() / 16));

	private static final LruCache<Long, Bitmap> MEMORY = new LruCache<Long, Bitmap>(CACHE_BYTES)
	{
		@Override protected int sizeOf(Long key, Bitmap value)
		{
			return value != null ? value.getByteCount() : 0;
		}
	};

	private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();

	private SessionCoverStore()
	{
	}

	public static File fileFor(Context context, long bookmarkId)
	{
		return new File(new File(context.getFilesDir(), COVER_DIR), bookmarkId + ".jpg");
	}

	/** 返回该设备最新保存的封面；不存在或解码失败时返回 null。 */
	public static Bitmap load(Context context, long bookmarkId)
	{
		if (context == null || bookmarkId <= 0)
			return null;
		Bitmap cached = MEMORY.get(bookmarkId);
		if (cached != null && !cached.isRecycled())
			return cached;

		File file = fileFor(context, bookmarkId);
		if (!file.isFile() || file.length() == 0)
			return null;

		try
		{
			BitmapFactory.Options bounds = new BitmapFactory.Options();
			bounds.inJustDecodeBounds = true;
			BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
			if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
				return null;

			int sample = 1;
			while (Math.max(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE * 2)
				sample *= 2;

			BitmapFactory.Options opts = new BitmapFactory.Options();
			opts.inSampleSize = sample;
			opts.inPreferredConfig = Bitmap.Config.RGB_565;
			Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
			if (decoded == null)
				return null;
			MEMORY.put(bookmarkId, decoded);
			return decoded;
		}
		catch (OutOfMemoryError | RuntimeException e)
		{
			Log.w(TAG, "Failed to load cover for " + bookmarkId, e);
			return null;
		}
	}

	/** 把封面应用到 ImageView；没有封面时恢复占位装饰并返回 false。 */
	public static boolean bind(ImageView cover, View decorGrid, View decorMonitor, Bitmap bitmap)
	{
		if (cover == null)
			return bitmap != null;
		if (bitmap != null && !bitmap.isRecycled())
		{
			cover.setImageBitmap(bitmap);
			cover.setVisibility(View.VISIBLE);
			if (decorGrid != null)
				decorGrid.setVisibility(View.INVISIBLE);
			if (decorMonitor != null)
				decorMonitor.setVisibility(View.INVISIBLE);
			return true;
		}
		cover.setImageDrawable(null);
		cover.setVisibility(View.GONE);
		if (decorGrid != null)
			decorGrid.setVisibility(View.VISIBLE);
		if (decorMonitor != null)
			decorMonitor.setVisibility(View.VISIBLE);
		return false;
	}

	/**
	 * 粗判一帧是否适合当封面：纯黑、纯白或几乎单色的画面（连接初期还没画出桌面）
	 * 直接拒绝，等下一次重试。
	 */
	public static boolean isUsableFrame(Bitmap frame)
	{
		if (frame == null || frame.isRecycled() || frame.getWidth() <= 0 || frame.getHeight() <= 0)
			return false;
		try
		{
			final int cols = 24;
			final int rows = 14;
			int minLum = 255;
			int maxLum = 0;
			for (int r = 0; r < rows; r++)
			{
				int y = Math.min(frame.getHeight() - 1,
				                 (int)((r + 0.5f) * frame.getHeight() / rows));
				for (int c = 0; c < cols; c++)
				{
					int x = Math.min(frame.getWidth() - 1,
					                 (int)((c + 0.5f) * frame.getWidth() / cols));
					int pixel = frame.getPixel(x, y);
					int lum = (((pixel >> 16) & 0xFF) * 299 + ((pixel >> 8) & 0xFF) * 587 +
					           (pixel & 0xFF) * 114) /
					          1000;
					if (lum < minLum)
						minLum = lum;
					if (lum > maxLum)
						maxLum = lum;
				}
			}
			return maxLum - minLum >= 16 && maxLum >= 20;
		}
		catch (RuntimeException e)
		{
			return false;
		}
	}

	/**
	 * 后台缩放并写入封面文件。frameCopy 由调用方复制好后交给本方法，本方法负责回收。
	 */
	public static void saveAsync(Context context, long bookmarkId, Bitmap frameCopy)
	{
		if (context == null || bookmarkId <= 0 || frameCopy == null)
		{
			if (frameCopy != null)
				frameCopy.recycle();
			return;
		}
		final Context appContext = context.getApplicationContext();
		try
		{
			WRITER.execute(() -> {
				try
				{
					writeCover(appContext, bookmarkId, frameCopy);
				}
				catch (OutOfMemoryError | RuntimeException e)
				{
					Log.w(TAG, "Failed to save cover for " + bookmarkId, e);
				}
				finally
				{
					if (!frameCopy.isRecycled())
						frameCopy.recycle();
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			frameCopy.recycle();
		}
	}

	private static void writeCover(Context context, long bookmarkId, Bitmap source)
	{
		int srcW = source.getWidth();
		int srcH = source.getHeight();
		if (srcW <= 0 || srcH <= 0)
			return;

		float scale = Math.min(1f, (float)MAX_EDGE / Math.max(srcW, srcH));
		int dstW = Math.max(1, Math.round(srcW * scale));
		int dstH = Math.max(1, Math.round(srcH * scale));
		Bitmap output = (dstW == srcW && dstH == srcH)
		                    ? source
		                    : Bitmap.createScaledBitmap(source, dstW, dstH, true);
		if (output == null)
			return;

		File dir = new File(context.getFilesDir(), COVER_DIR);
		if (!dir.exists() && !dir.mkdirs())
			return;
		File target = new File(dir, bookmarkId + ".jpg");
		File temp = new File(dir, bookmarkId + ".jpg.tmp");
		try
		{
			try (FileOutputStream out = new FileOutputStream(temp))
			{
				if (!output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out))
					return;
				out.flush();
			}
			if (target.exists() && !target.delete())
			{
				temp.delete();
				return;
			}
			if (!temp.renameTo(target))
			{
				temp.delete();
				return;
			}
			MEMORY.remove(bookmarkId);
		}
		catch (IOException e)
		{
			Log.w(TAG, "Failed to write cover for " + bookmarkId, e);
			temp.delete();
		}
		finally
		{
			if (output != source && !output.isRecycled())
				output.recycle();
		}
	}

	public static void delete(Context context, long bookmarkId)
	{
		if (context == null || bookmarkId <= 0)
			return;
		MEMORY.remove(bookmarkId);
		File file = fileFor(context, bookmarkId);
		if (file.exists() && !file.delete())
			Log.w(TAG, "Failed to delete cover for " + bookmarkId);
	}
}