package com.freerdp.freerdpcore.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ConnectionReferenceTest
{
	@Test public void nullAndMalformedReferencesAreRejected()
	{
		assertFalse(ConnectionReference.isBookmarkReference(null));
		assertFalse(ConnectionReference.isHostnameReference(null));
		assertFalse(ConnectionReference.isFileReference(null));
		assertEquals(-1, ConnectionReference.getBookmarkId(null));
		assertEquals(-1, ConnectionReference.getBookmarkId("MBMID/not-a-number"));
		assertEquals(-1, ConnectionReference.getBookmarkId("MBMID/"));
		assertEquals(-1, ConnectionReference.getBookmarkId("MBMID/12x"));
		assertEquals("", ConnectionReference.getHostname(null));
		assertEquals("", ConnectionReference.getFile(null));
	}

	@Test public void bookmarkIdIsParsedAndTrimmed()
	{
		assertEquals(42, ConnectionReference.getBookmarkId("MBMID/42"));
		assertEquals(42, ConnectionReference.getBookmarkId("MBMID/ 42 "));
		assertEquals(-1, ConnectionReference.getBookmarkId("MBMID/-0x10"));
		assertEquals(-1, ConnectionReference.getBookmarkId("MBMID/99999999999999999999999"));
	}

	@Test public void hostAndFileReferencesRoundTrip()
	{
		assertEquals("HOST/example.com:3390",
		             ConnectionReference.getHostnameReference("example.com:3390"));
		assertEquals("FILE/content://x%20y.rdp",
		             ConnectionReference.getFileReference("content://x%20y.rdp"));
		assertEquals("example.com:3390",
		             ConnectionReference.getHostname("HOST/example.com:3390"));
		assertEquals("content://x%20y.rdp",
		             ConnectionReference.getFile("FILE/content://x%20y.rdp"));
	}

	@Test public void hostWithoutPortHandlesIpv4HostnamesAndBrackets()
	{
		assertEquals("", ConnectionReference.getHostWithoutPort(null));
		assertEquals("host", ConnectionReference.getHostWithoutPort(" host:3390 "));
		assertEquals("host", ConnectionReference.getHostWithoutPort("host"));
		assertEquals("host", ConnectionReference.getHostWithoutPort("host:0"));
		assertEquals("host", ConnectionReference.getHostWithoutPort("host:70000"));
		assertEquals("host:abc", ConnectionReference.getHostWithoutPort("host:abc"));
		assertEquals("host:", ConnectionReference.getHostWithoutPort("host:"));
		assertEquals("::1", ConnectionReference.getHostWithoutPort("[::1]"));
		assertEquals("::1", ConnectionReference.getHostWithoutPort("[::1]:3391"));
		assertEquals("::1", ConnectionReference.getHostWithoutPort("[::1]:99999"));
		assertEquals("[::1]:abc", ConnectionReference.getHostWithoutPort("[::1]:abc"));
		assertEquals("[::1]junk", ConnectionReference.getHostWithoutPort("[::1]junk"));
		// Unbracketed IPv6 has multiple colons and must be left untouched.
		assertEquals("2001:db8::1", ConnectionReference.getHostWithoutPort("2001:db8::1"));
		assertEquals("2001:db8::1:3389",
		             ConnectionReference.getHostWithoutPort("2001:db8::1:3389"));
	}

	@Test public void portFromAddressHandlesIpv4HostnamesIpv6AndInvalidValues()
	{
		assertEquals(3389, ConnectionReference.getPortFromAddress(null, 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("host", 3389));
		assertEquals(3390, ConnectionReference.getPortFromAddress(" host:3390 ", 3389));
		assertEquals(1, ConnectionReference.getPortFromAddress("host:1", 3389));
		assertEquals(65535, ConnectionReference.getPortFromAddress("host:65535", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("host:0", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("host:65536", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("host:-1", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("host:abc", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("2001:db8::1", 3389));
		assertEquals(3391, ConnectionReference.getPortFromAddress("[::1]:3391", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("[::1]", 3389));
		assertEquals(3389, ConnectionReference.getPortFromAddress("::1:3391", 3389));
	}

	@Test public void portAndHostAgreeForCommonInputs()
	{
		String[] samples = new String[] { "server:3390", "[::1]:4000", "2001:db8::5", "plain" };
		for (String sample : samples)
		{
			String host = ConnectionReference.getHostWithoutPort(sample);
			int port = ConnectionReference.getPortFromAddress(sample, 3389);
			assertTrue(host.length() > 0);
			assertTrue(port >= 1 && port <= 65535);
		}
		assertEquals(3390, ConnectionReference.getPortFromAddress(
		                       ConnectionReference.getHostWithoutPort("x:3391") + ":3390", 3389));
		assertEquals("x:abc", ConnectionReference.getHostWithoutPort("x:abc"));
	}
}