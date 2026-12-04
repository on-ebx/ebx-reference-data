package com.on.ebx.refdata;

import java.io.InputStream;
import java.util.Properties;

/** Version, commit and build time written by build.sh into {@code version.properties} ("unknown" when absent). */
public final class RefDataVersion
{
	public static final String VERSION;
	public static final String COMMIT;
	public static final String BUILD_TIME;
	/** Changes at every build: appended to the hub page address so browsers reload it after an upgrade. */
	public static final String BUILD;

	static
	{
		final Properties properties = new Properties();
		try (InputStream input = RefDataVersion.class.getResourceAsStream("version.properties"))
		{
			if (input != null)
			{
				properties.load(input);
			}
		}
		catch (final Exception ex)
		{
			// keep the defaults
		}
		VERSION = properties.getProperty("version", "unknown");
		COMMIT = properties.getProperty("commit", "unknown");
		BUILD_TIME = properties.getProperty("buildTime", "");
		final String stamp = BUILD_TIME.replaceAll("[^0-9]", "");
		BUILD = stamp.isEmpty() ? VERSION : stamp;
	}

	/** True when the classes were built from a tree with uncommitted changes (not for a production server). */
	public static boolean fromModifiedTree()
	{
		return RefDataVersion.VERSION.endsWith("-dirty");
	}

	private RefDataVersion()
	{
	}
}
