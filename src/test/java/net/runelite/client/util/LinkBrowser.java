package net.runelite.client.util;

import com.blindfold.network.LocalSocksProxy;
import java.awt.Desktop;
import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Overrides RuneLite's LinkBrowser on the test/runtime classpath so login and web links
 * open in an isolated browser instance routed through LocalSocksProxy (Wisp / chosen adapter).
 */
public class LinkBrowser
{
	private static final Logger log = LoggerFactory.getLogger(LinkBrowser.class);
	public static void browse(String urlString)
	{
		if (urlString == null)
		{
			throw new NullPointerException("urlString is marked non-null but is null");
		}
		URI uri = URI.create(urlString);
		String scheme = uri.getScheme();
		if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
		{
			throw new IllegalArgumentException("Unsupported URI scheme: " + scheme);
		}

		new Thread(() -> openProxiedBrowser(uri), "ProxiedLinkBrowser").start();
	}

	public static void open(String directory)
	{
		new Thread(() -> {
			try
			{
				if (Desktop.isDesktopSupported())
				{
					Desktop.getDesktop().open(new File(directory));
				}
			}
			catch (Exception e)
			{
				log.warn("Failed to open directory {}", directory, e);
			}
		}, "LinkBrowserOpen").start();
	}

	private static void openProxiedBrowser(URI uri)
	{
		int port = LocalSocksProxy.getInstance().getPort();
		String browserExe = findChromiumBrowser();
		if (port > 0 && browserExe != null)
		{
			try
			{
				File profileDir = new File(System.getProperty("user.home"), ".runelite/browser-profile");
				profileDir.mkdirs();

				List<String> cmd = new ArrayList<>();
				cmd.add(browserExe);
				cmd.add("--proxy-server=socks5://127.0.0.1:" + port);
				cmd.add("--host-resolver-rules=MAP * ~NOTFOUND , EXCLUDE 127.0.0.1 , EXCLUDE localhost");
				cmd.add("--proxy-bypass-list=127.0.0.1;localhost");
				cmd.add("--user-data-dir=" + profileDir.getAbsolutePath());
				cmd.add("--no-first-run");
				cmd.add("--new-window");
				cmd.add(uri.toString());

				new ProcessBuilder(cmd).start();
				return;
			}
			catch (Exception e)
			{
				log.warn("Failed to launch proxied browser ({}), falling back to default", browserExe, e);
			}
		}

		try
		{
			if (Desktop.isDesktopSupported())
			{
				Desktop.getDesktop().browse(uri);
			}
		}
		catch (Exception e)
		{
			log.warn("Failed to browse {}", uri, e);
		}
	}

	private static String findChromiumBrowser()
	{
		String localAppData = System.getenv("LOCALAPPDATA");
		String programFiles = System.getenv("ProgramFiles");
		String programFilesX86 = System.getenv("ProgramFiles(x86)");

		String[] candidates = {
			localAppData != null ? localAppData + "\\Google\\Chrome\\Application\\chrome.exe" : null,
			programFiles != null ? programFiles + "\\Google\\Chrome\\Application\\chrome.exe" : null,
			programFilesX86 != null ? programFilesX86 + "\\Google\\Chrome\\Application\\chrome.exe" : null,
			programFilesX86 != null ? programFilesX86 + "\\Microsoft\\Edge\\Application\\msedge.exe" : null,
			programFiles != null ? programFiles + "\\Microsoft\\Edge\\Application\\msedge.exe" : null
		};

		for (String path : candidates)
		{
			if (path != null && new File(path).isFile())
			{
				return path;
			}
		}
		return null;
	}
}
