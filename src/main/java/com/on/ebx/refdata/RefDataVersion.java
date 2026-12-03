package com.on.ebx.refdata;

import java.io.InputStream;
import java.util.Properties;

/** Version and build stamp written by build.sh into {@code version.properties} ("dev" when absent). */
public final class RefDataVersion
{
	public static final String VERSION;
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
		VERSION = properties.getProperty("version", "dev");
		BUILD = properties.getProperty("build", "dev");
	}

	private RefDataVersion()
	{
	}
}
