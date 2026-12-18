package com.blindfold;

import com.blindfold.network.LocalSocksProxy;
import com.blindfold.network.LocalSocksProxy.AdapterInfo;
import com.blindfold.network.NetworkSelectorPlugin;
import com.blindfold.network.WispClient;
import com.toofifty.easyblastfurnace.EasyBlastFurnacePlugin;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class BlindfoldPluginTest
{
	private static final String APP_TITLE = "Google Chrome";
	private static final String[] WISP_PRESETS = {
		"wss://consumer-monkhood-humility.ngrok-free.dev/",
		"wss://unkernel-home.pages.dev/wisp/",
		""
	};

	private static class LaunchChoice
	{
		final AdapterInfo adapter;
		final String wispUrl;

		LaunchChoice(AdapterInfo adapter, String wispUrl)
		{
			this.adapter = adapter;
			this.wispUrl = wispUrl;
		}
	}

	public static void main(String[] args) throws Exception
	{
		String appPath = System.getProperty("jpackage.app-path");
		if (appPath != null && !appPath.isEmpty())
		{
			File portableHome = new File(new File(appPath).getParentFile(), "portable-home");
			portableHome.mkdirs();
			System.setProperty("user.home", portableHome.getAbsolutePath());
		}
		if (args.length == 0)
		{
			args = new String[]{"--developer-mode"};
		}

		LocalSocksProxy proxy = LocalSocksProxy.getInstance();
		proxy.start();
		String proxyPortStr = Integer.toString(proxy.getPort());
		System.setProperty("socksProxyHost", "127.0.0.1");
		System.setProperty("socksProxyPort", proxyPortStr);
		System.setProperty("http.proxyHost", "127.0.0.1");
		System.setProperty("http.proxyPort", proxyPortStr);
		System.setProperty("https.proxyHost", "127.0.0.1");
		System.setProperty("https.proxyPort", proxyPortStr);
		System.setProperty("http.nonProxyHosts", "localhost|127.0.0.1");

		List<Image> chromeIcons = Arrays.asList(
			createChromeIcon(16),
			createChromeIcon(24),
			createChromeIcon(32),
			createChromeIcon(48),
			createChromeIcon(64),
			createChromeIcon(128)
		);

		String preAdapter = System.getenv("BLINDFOLD_ADAPTER");
		String preWispUrl = System.getenv("BLINDFOLD_WISP_URL");

		while (true)
		{
			LaunchChoice chosen;
			if (preAdapter != null)
			{
				AdapterInfo matched = findAdapterByName(preAdapter);
				chosen = new LaunchChoice(matched, preWispUrl != null ? preWispUrl.trim() : "");
				preAdapter = null;
			}
			else
			{
				chosen = promptForConnection(chromeIcons);
			}
			if (chosen == null)
			{
				System.exit(0);
				return;
			}

			proxy.setBindAdapter(chosen.adapter);
			if (!chosen.wispUrl.isEmpty())
			{
				try
				{
					proxy.setWispServer(chosen.wispUrl);
				}
				catch (Exception e)
				{
					JOptionPane.showMessageDialog(
						null,
						"Could not connect to Wisp server:\n" + e.getMessage(),
						"Connection Error",
						JOptionPane.ERROR_MESSAGE
					);
					continue;
				}
			}
			break;
		}

		disableCustomChrome();
		startWindowMasker(chromeIcons);
		ExternalPluginManager.loadBuiltin(
			NetworkSelectorPlugin.class,
			EasyBlastFurnacePlugin.class
		);
		RuneLite.main(args);
	}

	private static final String[] UNUSED_BUILTIN_PLUGINS = {
		"accountplugin", "agilityplugin", "ammoplugin", "animationsmoothingplugin", "antidragplugin",
		"attackstylesplugin", "banktagsplugin", "barbarianassaultplugin", "barrowsplugin", "blastmineplugin",
		"boostsplugin", "bosstimersplugin", "cannonplugin", "chatchannelplugin", "chatcommandsplugin",
		"chatfilterplugin", "chathistoryplugin", "chatnotificationsplugin", "cluescrollplugin",
		"combatlevelplugin", "cookingplugin", "corpplugin", "crowdsourcingplugin", "customcursorplugin",
		"dailytasksplugin", "defaultworldplugin", "devtoolsplugin", "diaryrequirementsplugin",
		"discordplugin", "dpscounterplugin", "driftnetplugin", "emojiplugin", "entityhiderplugin",
		"examineplugin", "fairyringplugin", "fishingplugin", "fpsplugin", "friendlistplugin",
		"friendnotesplugin", "grandexchangeplugin", "grounditemsplugin", "groundmarkerplugin",
		"herbiboarplugin", "hiscoreplugin", "hunterplugin", "idlenotifierplugin", "implingsplugin",
		"infoplugin", "instancemapplugin", "interacthighlightplugin", "interfacestylesplugin",
		"inventorygridplugin", "inventorytagsplugin", "inventoryviewerplugin", "itemchargeplugin",
		"itemidentificationplugin", "itempricesplugin", "itemstatplugin", "kingdomplugin",
		"kourendlibraryplugin", "logouttimerplugin", "loottrackerplugin", "lowmemoryplugin",
		"metronomeplugin", "minimapplugin", "miningplugin", "motherlodeplugin", "mousehighlightplugin",
		"mtaplugin", "musicplugin", "nightmarezoneplugin", "notesplugin", "npcaggroareaplugin",
		"npcindicatorsplugin", "objectindicatorsplugin", "opponentinfoplugin", "partyplugin",
		"pestcontrolplugin", "playerindicatorsplugin", "pohplugin", "poisonplugin", "prayerplugin",
		"puzzlesolverplugin", "pyramidplunderplugin", "questlistplugin", "raidsplugin",
		"randomeventplugin", "regenmeterplugin", "reportbuttonplugin", "roofremovalplugin",
		"runecraftplugin", "runenergyplugin", "runepouchplugin", "screenmarkerplugin",
		"screenshotplugin", "skillcalculatorplugin", "skyboxplugin", "slayerplugin", "smeltingplugin",
		"specialcounterplugin", "spellbookplugin", "statusbarsplugin", "stretchedmodeplugin",
		"teamplugin", "tearsofguthixplugin", "tileindicatorsplugin", "timersandbuffsplugin",
		"timestampplugin", "timetrackingplugin", "tithefarmplugin", "twitchplugin", "virtuallevelsplugin",
		"wikiplugin", "wintertodtplugin", "woodcuttingplugin", "worldmapplugin", "xpdropplugin",
		"xpglobesplugin", "xptrackerplugin", "xpupdaterplugin", "zalcanoplugin"
	};

	private static void disableCustomChrome()
	{
		File profilesDir = new File(System.getProperty("user.home"), ".runelite/profiles2");
		File[] files = profilesDir.listFiles((dir, name) -> name.startsWith("default-") && name.endsWith(".properties"));
		if (files == null)
		{
			return;
		}
		for (File f : files)
		{
			Properties props = new Properties();
			try (FileInputStream in = new FileInputStream(f))
			{
				props.load(in);
			}
			catch (Exception ignored)
			{
				continue;
			}
			boolean changed = false;
			if (!"false".equals(props.getProperty("runelite.uiEnableCustomChrome")))
			{
				props.setProperty("runelite.uiEnableCustomChrome", "false");
				changed = true;
			}
			for (String pluginKey : UNUSED_BUILTIN_PLUGINS)
			{
				String propKey = "runelite." + pluginKey;
				if (!"false".equals(props.getProperty(propKey)))
				{
					props.setProperty(propKey, "false");
					changed = true;
				}
			}
			if (changed)
			{
				try (FileOutputStream out = new FileOutputStream(f))
				{
					props.store(out, null);
				}
				catch (Exception ignored)
				{
				}
			}
		}
	}

	private static void startWindowMasker(List<Image> icons)
	{
		Image trayImg = icons.get(0);
		SwingUtilities.invokeLater(() -> {
			Timer timer = new Timer(50, e -> {
				for (Frame f : Frame.getFrames())
				{
					if (f.getClass().getName().endsWith("SplashScreen"))
					{
						if (f.isVisible())
						{
							f.setVisible(false);
						}
						continue;
					}
					if (!APP_TITLE.equals(f.getTitle()) || f.getIconImages().size() != icons.size())
					{
						f.setTitle(APP_TITLE);
						f.setIconImages(icons);
					}
				}
				if (SystemTray.isSupported())
				{
					for (TrayIcon ti : SystemTray.getSystemTray().getTrayIcons())
					{
						if (!APP_TITLE.equals(ti.getToolTip()))
						{
							ti.setToolTip(APP_TITLE);
							ti.setImage(trayImg);
						}
					}
				}
			});
			timer.setRepeats(true);
			timer.start();
		});
	}

	private static LaunchChoice promptForConnection(List<Image> icons) throws Exception
	{
		List<AdapterInfo> adapters = LocalSocksProxy.listAvailableAdapters();
		CompletableFuture<LaunchChoice> future = new CompletableFuture<>();

		SwingUtilities.invokeLater(() -> {
			JFrame frame = new JFrame(APP_TITLE);
			frame.setIconImages(icons);
			frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
			frame.setAlwaysOnTop(true);
			frame.setResizable(false);

			JPanel panel = new JPanel(new BorderLayout(0, 12));
			panel.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

			JPanel form = new JPanel(new GridBagLayout());
			GridBagConstraints c = new GridBagConstraints();
			c.fill = GridBagConstraints.HORIZONTAL;
			c.weightx = 1.0;
			c.gridx = 0;
			c.gridy = 0;
			c.insets = new Insets(0, 0, 4, 0);

			form.add(new JLabel("Network Adapter (used for direct connections):"), c);

			c.gridy++;
			c.insets = new Insets(0, 0, 10, 0);
			JComboBox<AdapterInfo> combo = new JComboBox<>(adapters.toArray(new AdapterInfo[0]));
			combo.setPreferredSize(new Dimension(400, 28));
			form.add(combo, c);

			c.gridy++;
			c.insets = new Insets(0, 0, 4, 0);
			form.add(new JLabel("Wisp Server URL (optional, e.g. wss://host/wisp/):"), c);

			c.gridy++;
			c.insets = new Insets(0, 0, 6, 0);
			JComboBox<String> wispCombo = new JComboBox<>(WISP_PRESETS);
			wispCombo.setEditable(true);
			wispCombo.setPreferredSize(new Dimension(400, 28));
			form.add(wispCombo, c);

			c.gridy++;
			c.insets = new Insets(0, 0, 0, 0);
			JLabel statusLabel = new JLabel(" ");
			form.add(statusLabel, c);

			panel.add(form, BorderLayout.CENTER);

			JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
			JButton testWispBtn = new JButton("Test Wisp IP");
			JButton cancelBtn = new JButton("Cancel");
			JButton launchBtn = new JButton("Launch");
			buttons.add(testWispBtn);
			buttons.add(cancelBtn);
			buttons.add(launchBtn);
			panel.add(buttons, BorderLayout.SOUTH);

			testWispBtn.addActionListener(e -> {
				String url = getComboText(wispCombo);
				testWispBtn.setEnabled(false);
				statusLabel.setForeground(Color.DARK_GRAY);
				statusLabel.setText("Testing Wisp connection...");
				CompletableFuture.runAsync(() -> {
					try
					{
						String exitIp = WispClient.testExitIp(url);
						SwingUtilities.invokeLater(() -> {
							statusLabel.setForeground(new Color(0, 128, 0));
							statusLabel.setText("Wisp OK — Exit IP: " + exitIp);
							testWispBtn.setEnabled(true);
						});
					}
					catch (Exception ex)
					{
						SwingUtilities.invokeLater(() -> {
							statusLabel.setForeground(Color.RED);
							statusLabel.setText("Error: " + ex.getMessage());
							testWispBtn.setEnabled(true);
						});
					}
				});
			});

			launchBtn.addActionListener(e -> {
				String url = getComboText(wispCombo);
				future.complete(new LaunchChoice((AdapterInfo) combo.getSelectedItem(), url));
				frame.dispose();
			});
			cancelBtn.addActionListener(e -> {
				future.complete(null);
				frame.dispose();
			});
			frame.addWindowListener(new WindowAdapter()
			{
				@Override
				public void windowClosing(WindowEvent e)
				{
					future.complete(null);
				}
			});

			frame.setContentPane(panel);
			frame.getRootPane().setDefaultButton(launchBtn);
			frame.pack();
			frame.setLocationRelativeTo(null);
			frame.setVisible(true);
			frame.toFront();
			frame.requestFocus();
		});

		return future.get();
	}

	private static AdapterInfo findAdapterByName(String name)
	{
		List<AdapterInfo> adapters = LocalSocksProxy.listAvailableAdapters();
		for (AdapterInfo info : adapters)
		{
			if (info.getName().equals(name))
			{
				return info;
			}
		}
		return adapters.isEmpty() ? null : adapters.get(0);
	}

	private static String getComboText(JComboBox<String> combo)
	{
		Object editorVal = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
		return editorVal == null ? "" : editorVal.toString().trim();
	}

	private static Image createChromeIcon(int size)
	{
		try (InputStream is = BlindfoldPluginTest.class.getResourceAsStream("/chrome.png"))
		{
			if (is != null)
			{
				BufferedImage src = ImageIO.read(is);
				if (src != null)
				{
					if (src.getWidth() == size && src.getHeight() == size)
					{
						return src;
					}
					BufferedImage scaled = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
					Graphics2D g = scaled.createGraphics();
					g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
					g.drawImage(src, 0, 0, size, size, null);
					g.dispose();
					return scaled;
				}
			}
		}
		catch (Exception ignored)
		{
		}
		return new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
	}
}
