/*
   Android Session Auth Dialogs

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz
   Copyright 2026 Ibrahim Sevinc <ibrahim.sevinc.mail@gmail.com>

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
 */

package com.freerdp.freerdpcore.presentation;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.freerdp.freerdpcore.R;
import com.freerdp.freerdpcore.services.LibFreeRDP;

/**
 * Owns every dialog that the FreeRDP session may need: the connect-progress
 * spinner, the credentials prompt, and the certificate verification dialogs.
 * The auth/verify methods block the calling (background) thread until the user
 * dismisses the dialog on the UI thread, or until cancelPending() is called.
 */
public class SessionDialogs
{
	/** Notified when the user cancels any of the dialogs. */
	public interface OnUserCancelListener
	{
		void onUserCancel();
	}

	/** Notified when the user cancels the connection-progress dialog. */
	public interface OnConnectCancelListener
	{
		void onConnectCancel();
	}

	private final Activity activity;
	private final OnUserCancelListener cancelListener;
	private final Handler mainHandler = new Handler(Looper.getMainLooper());

	private final AlertDialog dlgVerifyCertificate;
	private final AlertDialog dlgUserCredentials;
	private final AlertDialog dlgExperimental;
	private final View userCredView;

	private AlertDialog progressDialog;
	private AlertDialog activeDialog;

	private final Object dialogLock = new Object();
	private boolean dialogDone;
	private boolean dialogResult;
	private volatile boolean cancelled;
	private String credentialUsername = "";
	private String credentialDomain = "";
	private String credentialPassword = "";

	public SessionDialogs(Activity activity, OnUserCancelListener cancelListener)
	{
		this.activity = activity;
		this.cancelListener = cancelListener;

		dlgVerifyCertificate =
		    new AlertDialog.Builder(activity)
		        .setTitle(R.string.dlg_title_verify_certificate)
		        .setPositiveButton(android.R.string.yes, (dialog, which) -> completeDialog(true))
		        .setNegativeButton(android.R.string.no, (dialog, which) -> {
			        notifyCancel();
			        completeDialog(false);
		        })
		        .setCancelable(false)
		        .create();

		userCredView = activity.getLayoutInflater().inflate(R.layout.credentials, null, true);
		dlgUserCredentials =
		    new AlertDialog.Builder(activity)
		        .setView(userCredView)
		        .setTitle(R.string.dlg_title_credentials)
		        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
			        captureCredentials();
			        completeDialog(true);
		        })
		        .setNegativeButton(android.R.string.cancel, (dialog, which) -> {
			        notifyCancel();
			        completeDialog(false);
		        })
		        .setCancelable(false)
		        .create();

		dlgExperimental =
		    new AlertDialog.Builder(activity)
		        .setTitle(R.string.dlg_title_experimental_feature)
		        .setPositiveButton(R.string.menu_app_settings, (dialog, which) -> {
			        openExperimentalSettings();
			        completeDialog(true);
		        })
		        .setNegativeButton(android.R.string.cancel, (dialog, which) -> {
			        notifyCancel();
			        completeDialog(false);
		        })
		        .setCancelable(false)
		        .create();
	}

	private void captureCredentials()
	{
		final String u =
		    ((EditText)userCredView.findViewById(R.id.editTextUsername)).getText().toString();
		final String d =
		    ((EditText)userCredView.findViewById(R.id.editTextDomain)).getText().toString();
		final String p =
		    ((EditText)userCredView.findViewById(R.id.editTextPassword)).getText().toString();
		synchronized (dialogLock)
		{
			credentialUsername = u;
			credentialDomain = d;
			credentialPassword = p;
		}
	}

	/**
	 * Shows the credentials dialog and blocks until the user dismisses it.
	 * On OK the buffers are overwritten with the entered values.
	 */
	public boolean promptCredentials(StringBuilder username, StringBuilder domain,
	                                 StringBuilder password)
	{
		if (Looper.myLooper() == Looper.getMainLooper())
			return false;
		if (!prepareDialog())
			return false;

		final String initialUser = username != null ? username.toString() : "";
		final String initialDomain = domain != null ? domain.toString() : "";
		final String initialPassword = password != null ? password.toString() : "";

		postDialogShow(dlgUserCredentials, () -> {
			((EditText)userCredView.findViewById(R.id.editTextUsername)).setText(initialUser);
			((EditText)userCredView.findViewById(R.id.editTextDomain)).setText(initialDomain);
			((EditText)userCredView.findViewById(R.id.editTextPassword)).setText(initialPassword);
		});

		boolean accepted = awaitDialogResult();
		if (accepted)
		{
			final String u, d, p;
			synchronized (dialogLock)
			{
				u = credentialUsername;
				d = credentialDomain;
				p = credentialPassword;
			}
			if (username != null)
			{
				username.setLength(0);
				username.append(u);
			}
			if (domain != null)
			{
				domain.setLength(0);
				domain.append(d);
			}
			if (password != null)
			{
				password.setLength(0);
				password.append(p);
			}
		}
		return accepted;
	}

	/**
	 * Shows the certificate verification dialog. Returns 1 if accepted, 0 otherwise.
	 */
	public int verifyCertificate(String host, long port, String subject, String issuer,
	                             String fingerprint, long flags)
	{
		if (Looper.myLooper() == Looper.getMainLooper())
			return 0;
		if (!prepareDialog())
			return 0;

		String msg = activity.getResources().getString(R.string.dlg_msg_verify_certificate);
		String type = "RDP-Server";
		if ((flags & LibFreeRDP.VERIFY_CERT_FLAG_GATEWAY) != 0)
			type = "RDP-Gateway";
		if ((flags & LibFreeRDP.VERIFY_CERT_FLAG_REDIRECT) != 0)
			type = "RDP-Redirect";
		msg += "\n\n" + type + ": " + host + ":" + port;
		msg += "\n\nSubject: " + subject + "\nIssuer: " + issuer;
		if ((flags & LibFreeRDP.VERIFY_CERT_FLAG_FP_IS_PEM) != 0)
			msg += "\nCertificate: " + fingerprint;
		else
			msg += "\nFingerprint: " + fingerprint;

		final String message = msg;
		postDialogShow(dlgVerifyCertificate, () -> dlgVerifyCertificate.setMessage(message));
		return awaitDialogResult() ? 1 : 0;
	}

	/**
	 * Shows the certificate-changed verification dialog. Returns 1 if accepted, 0 otherwise.
	 */
	public int verifyChangedCertificate(String host, long port, String subject, String issuer,
	                                    String fingerprint, long flags)
	{
		// The "changed" variant currently shows the same information as the
		// regular verify dialog (matches prior behaviour).
		return verifyCertificate(host, port, subject, issuer, fingerprint, flags);
	}

	/** Shows an "experimental feature" notice and blocks the calling thread until dismissed. */
	public void showExperimentalBlocked(String featureName)
	{
		if (Looper.myLooper() == Looper.getMainLooper())
			return;
		if (!prepareDialog())
			return;

		final String message =
		    activity.getString(R.string.dlg_msg_experimental_feature, featureName);
		postDialogShow(dlgExperimental, () -> dlgExperimental.setMessage(message));
		awaitDialogResult();
	}

	private void openExperimentalSettings()
	{
		if (activity.isFinishing() || activity.isDestroyed())
			return;
		try
		{
			activity.startActivity(new Intent(activity, AdvancedSettingsActivity.class));
		}
		catch (RuntimeException ignored)
		{
		}
	}

	private boolean prepareDialog()
	{
		synchronized (dialogLock)
		{
			if (cancelled)
				return false;
			dialogDone = false;
			dialogResult = false;
			return true;
		}
	}

	private void completeDialog(boolean result)
	{
		synchronized (dialogLock)
		{
			dialogResult = result;
			dialogDone = true;
			dialogLock.notifyAll();
		}
	}

	private boolean awaitDialogResult()
	{
		synchronized (dialogLock)
		{
			while (!dialogDone && !cancelled)
			{
				try
				{
					dialogLock.wait();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					dialogDone = true;
					dialogResult = false;
					break;
				}
			}
			return dialogDone && dialogResult && !cancelled;
		}
	}

	private void postDialogShow(final AlertDialog dialog, final Runnable prepareUi)
	{
		mainHandler.post(() -> {
			synchronized (dialogLock)
			{
				if (cancelled || dialogDone)
					return;
				if (activity.isFinishing() || activity.isDestroyed())
				{
					completeDialog(false);
					return;
				}
				activeDialog = dialog;
			}
			try
			{
				prepareUi.run();
				if (!dialog.isShowing())
					dialog.show();
			}
			catch (RuntimeException e)
			{
				completeDialog(false);
			}
		});
	}

	private void notifyCancel()
	{
		if (cancelListener != null)
			cancelListener.onUserCancel();
	}

	/**
	 * Builds and shows a non-blocking connect-progress dialog. Subsequent calls
	 * replace any previously shown progress dialog.
	 */
	public void showProgress(String title, final OnConnectCancelListener listener)
	{
		if (Looper.myLooper() != Looper.getMainLooper())
		{
			mainHandler.post(() -> showProgress(title, listener));
			return;
		}
		if (cancelled || activity.isFinishing() || activity.isDestroyed())
			return;
		dismissProgressOnMain();

		int pad = (int)TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24,
		                                         activity.getResources().getDisplayMetrics());
		LinearLayout content = new LinearLayout(activity);
		content.setOrientation(LinearLayout.HORIZONTAL);
		content.setPadding(pad, pad, pad, pad);
		content.setGravity(Gravity.CENTER_VERTICAL);

		ProgressBar progressBar = new ProgressBar(activity);
		progressBar.setIndeterminate(true);
		content.addView(progressBar,
		                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
		                                              ViewGroup.LayoutParams.WRAP_CONTENT));

		TextView messageView = new TextView(activity);
		messageView.setText(R.string.dlg_msg_connecting);
		LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
		    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		textParams.leftMargin = pad;
		content.addView(messageView, textParams);

		final AlertDialog dialog =
		    new AlertDialog.Builder(activity)
		        .setTitle(title)
		        .setView(content)
		        .setNegativeButton(android.R.string.cancel, (d, which) -> {
			        if (listener != null)
				        listener.onConnectCancel();
		        })
		        .setCancelable(false)
		        .create();
		progressDialog = dialog;
		try
		{
			dialog.show();
		}
		catch (RuntimeException e)
		{
			if (progressDialog == dialog)
				progressDialog = null;
		}
	}

	/** Dismisses the connect-progress dialog if it is currently shown. */
	public void dismissProgress()
	{
		if (Looper.myLooper() == Looper.getMainLooper())
			dismissProgressOnMain();
		else
			mainHandler.post(this::dismissProgressOnMain);
	}

	private void dismissProgressOnMain()
	{
		if (progressDialog != null)
		{
			final AlertDialog dialog = progressDialog;
			progressDialog = null;
			try
			{
				dialog.dismiss();
			}
			catch (RuntimeException ignored)
			{
			}
		}
	}

	/**
	 * Wakes any background thread blocked in a dialog and dismisses UI dialogs.
	 * Must be called when the owning Activity is destroyed.
	 */
	public void cancelPending()
	{
		final AlertDialog blocking;
		synchronized (dialogLock)
		{
			cancelled = true;
			dialogDone = true;
			dialogResult = false;
			dialogLock.notifyAll();
			blocking = activeDialog;
			activeDialog = null;
		}
		Runnable dismiss = () -> {
			if (blocking != null)
			{
				try
				{
					blocking.dismiss();
				}
				catch (RuntimeException ignored)
				{
				}
			}
			dismissProgressOnMain();
		};
		if (Looper.myLooper() == Looper.getMainLooper())
			dismiss.run();
		else
			mainHandler.post(dismiss);
	}
}