/*
   A RDP connection reference. References can use bookmark ids or hostnames to connect to a RDP
   server.

   Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz

   This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
   If a copy of the MPL was not distributed with this file, You can obtain one at
   http://mozilla.org/MPL/2.0/.
*/

package com.freerdp.freerdpcore.domain;

public class ConnectionReference
{
	public static final String PATH_MANUAL_BOOKMARK_ID = "MBMID/";
	public static final String PATH_HOSTNAME = "HOST/";
	public static final String PATH_FILE = "FILE/";
	public static final int DEFAULT_RDP_PORT = 3389;

	public static String getBookmarkReference(long bookmarkId)
	{
		return (PATH_MANUAL_BOOKMARK_ID + bookmarkId);
	}

	public static String getHostnameReference(String hostname)
	{
		return (PATH_HOSTNAME + (hostname != null ? hostname : ""));
	}

	public static String getFileReference(String uri)
	{
		return (PATH_FILE + (uri != null ? uri : ""));
	}

	public static boolean isBookmarkReference(String refStr)
	{
		return refStr != null && refStr.startsWith(PATH_MANUAL_BOOKMARK_ID);
	}

	public static boolean isHostnameReference(String refStr)
	{
		return refStr != null && refStr.startsWith(PATH_HOSTNAME);
	}

	public static boolean isFileReference(String refStr)
	{
		return refStr != null && refStr.startsWith(PATH_FILE);
	}

	/** Returns the bookmark id, or -1 when the reference is missing or malformed. */
	public static long getBookmarkId(String refStr)
	{
		if (!isBookmarkReference(refStr))
			return -1;
		try
		{
			return Long.parseLong(refStr.substring(PATH_MANUAL_BOOKMARK_ID.length()).trim());
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}

	public static String getHostname(String refStr)
	{
		if (!isHostnameReference(refStr))
			return "";
		return refStr.substring(PATH_HOSTNAME.length());
	}

	public static String getFile(String refStr)
	{
		if (!isFileReference(refStr))
			return "";
		return refStr.substring(PATH_FILE.length());
	}

	/**
	 * Splits an optional ":port" suffix from a user-entered host/address.
	 * IPv6 literals must be bracketed ("[::1]:3389"); unbracketed IPv6 addresses are kept as-is.
	 */
	public static String getHostWithoutPort(String address)
	{
		if (address == null)
			return "";
		String s = address.trim();
		if (s.startsWith("["))
		{
			int end = s.indexOf(']');
			if (end > 1)
			{
				if (end == s.length() - 1)
					return s.substring(1, end);
				if (s.charAt(end + 1) == ':' && isDigits(s.substring(end + 2)))
					return s.substring(1, end);
			}
			return s;
		}
		int colon = s.lastIndexOf(':');
		if (colon > 0 && s.indexOf(':') == colon && isDigits(s.substring(colon + 1)))
			return s.substring(0, colon);
		return s;
	}

	/** Returns the explicit port of a host/address, or defaultPort when absent/invalid. */
	public static int getPortFromAddress(String address, int defaultPort)
	{
		if (address == null)
			return defaultPort;
		String s = address.trim();
		int colon;
		if (s.startsWith("["))
		{
			int end = s.indexOf(']');
			if (end < 0 || end + 1 >= s.length() || s.charAt(end + 1) != ':')
				return defaultPort;
			colon = end + 1;
		}
		else
		{
			colon = s.lastIndexOf(':');
			if (colon <= 0 || s.indexOf(':') != colon)
				return defaultPort;
		}
		try
		{
			int port = Integer.parseInt(s.substring(colon + 1).trim());
			return port >= 1 && port <= 65535 ? port : defaultPort;
		}
		catch (NumberFormatException e)
		{
			return defaultPort;
		}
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