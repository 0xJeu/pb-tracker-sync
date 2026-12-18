package com.pbtracker;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SyncFingerprintTest
{
	@Test
	public void isIndependentOfMapIterationOrder()
	{
		Map<String, Double> a = new LinkedHashMap<>();
		a.put("zulrah", 42.6);
		a.put("vorkath", 78.0);

		Map<String, Double> b = new LinkedHashMap<>();
		b.put("vorkath", 78.0);
		b.put("zulrah", 42.6);

		assertEquals(
			SyncFingerprint.compute("acct-a", "Zezima", a, "backend"),
			SyncFingerprint.compute("acct-a", "Zezima", b, "backend"));
	}

	@Test
	public void producesA64CharacterHexDigest()
	{
		String fingerprint = SyncFingerprint.compute("acct-a", "Zezima", new TreeMap<>(), "backend");
		assertEquals(64, fingerprint.length());
		assertTrue(fingerprint.matches("[0-9a-f]{64}"));
	}

	@Test
	public void changesWhenAccountHashChanges()
	{
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);

		assertNotEquals(
			SyncFingerprint.compute("acct-a", "Zezima", pbs, "backend"),
			SyncFingerprint.compute("acct-b", "Zezima", pbs, "backend"));
	}

	@Test
	public void changesWhenDisplayNameChanges()
	{
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);

		assertNotEquals(
			SyncFingerprint.compute("acct-a", "Zezima", pbs, "backend"),
			SyncFingerprint.compute("acct-a", "ZezimaTwo", pbs, "backend"));
	}

	@Test
	public void normalizesDisplayNameCaseAndWhitespace()
	{
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);

		assertEquals(
			SyncFingerprint.compute("acct-a", "Zezima", pbs, "backend"),
			SyncFingerprint.compute("acct-a", "  ZEZIMA  ", pbs, "backend"));
	}

	@Test
	public void displayNameNormalizationIsStableUnderTurkishLocale()
	{
		Locale original = Locale.getDefault();
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);
		try
		{
			Locale.setDefault(Locale.ENGLISH);
			String english = SyncFingerprint.compute("acct-a", "IRON", pbs, "backend");
			Locale.setDefault(new Locale("tr", "TR"));
			assertEquals(english, SyncFingerprint.compute("acct-a", "IRON", pbs, "backend"));
		}
		finally
		{
			Locale.setDefault(original);
		}
	}

	@Test
	public void changesWhenAPbValueChanges()
	{
		Map<String, Double> a = new TreeMap<>();
		a.put("zulrah", 42.6);

		Map<String, Double> b = new TreeMap<>();
		b.put("zulrah", 42.5);

		assertNotEquals(
			SyncFingerprint.compute("acct-a", "Zezima", a, "backend"),
			SyncFingerprint.compute("acct-a", "Zezima", b, "backend"));
	}

	@Test
	public void changesWhenABossKeyIsAddedOrRemoved()
	{
		Map<String, Double> a = new TreeMap<>();
		a.put("zulrah", 42.6);

		Map<String, Double> b = new TreeMap<>();
		b.put("zulrah", 42.6);
		b.put("vorkath", 78.0);

		assertNotEquals(
			SyncFingerprint.compute("acct-a", "Zezima", a, "backend"),
			SyncFingerprint.compute("acct-a", "Zezima", b, "backend"));
	}

	@Test
	public void doesNotCollideWhenDelimiterCharacterShiftsBetweenAccountHashAndDisplayName()
	{
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);

		assertNotEquals(
			SyncFingerprint.compute("x|y", "z", pbs, "backend"),
			SyncFingerprint.compute("x", "y|z", pbs, "backend"));
	}

	@Test
	public void isStableAcrossRepeatedCallsWithTheSameInput()
	{
		Map<String, Double> pbs = new TreeMap<>();
		pbs.put("zulrah", 42.6);

		assertEquals(
			SyncFingerprint.compute("acct-a", "Zezima", pbs, "backend"),
			SyncFingerprint.compute("acct-a", "Zezima", pbs, "backend"));
	}
}
