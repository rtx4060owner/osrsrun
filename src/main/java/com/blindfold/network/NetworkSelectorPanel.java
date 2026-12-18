package com.blindfold.network;

import com.blindfold.network.LocalSocksProxy.AdapterInfo;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;

public class NetworkSelectorPanel extends PluginPanel
{
	private static final String[] WISP_PRESETS = {
		"wss://consumer-monkhood-humility.ngrok-free.dev/",
		"wss://unkernel-home.pages.dev/wisp/",
		""
	};

	private final NetworkSelectorConfig config;
	private final JComboBox<AdapterInfo> adapterCombo = new JComboBox<>();
	private final JComboBox<String> wispCombo = new JComboBox<>(WISP_PRESETS);
	private final JLabel statusLabel = new JLabel();
	private boolean updating;

	public NetworkSelectorPanel(NetworkSelectorConfig config)
	{
		this.config = config;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(new EmptyBorder(10, 10, 10, 10));

		JPanel content = new JPanel(new GridBagLayout());
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);

		GridBagConstraints c = new GridBagConstraints();
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		c.gridx = 0;
		c.gridy = 0;
		c.insets = new Insets(0, 0, 6, 0);

		JLabel title = new JLabel("Network Adapter");
		title.setForeground(Color.WHITE);
		content.add(title, c);

		c.gridy++;
		adapterCombo.addActionListener(e -> {
			if (!updating)
			{
				onAdapterSelected();
			}
		});
		content.add(adapterCombo, c);

		c.gridy++;
		JButton refreshButton = new JButton("Refresh Adapters");
		refreshButton.addActionListener(e -> refreshAdapters());
		content.add(refreshButton, c);

		c.gridy++;
		c.insets = new Insets(12, 0, 4, 0);
		JLabel wispTitle = new JLabel("Wisp Server URL");
		wispTitle.setForeground(Color.WHITE);
		content.add(wispTitle, c);

		c.gridy++;
		c.insets = new Insets(0, 0, 6, 0);
		wispCombo.setEditable(true);
		wispCombo.setSelectedItem(config.wispServerUrl());
		content.add(wispCombo, c);

		c.gridy++;
		JButton connectWispButton = new JButton("Connect Wisp");
		connectWispButton.addActionListener(e -> {
			Object item = wispCombo.getEditor().getItem();
			connectWisp(item == null ? "" : item.toString());
		});
		content.add(connectWispButton, c);

		c.gridy++;
		JButton disconnectWispButton = new JButton("Disconnect Wisp");
		disconnectWispButton.addActionListener(e -> {
			wispCombo.setSelectedItem("");
			connectWisp("");
		});
		content.add(disconnectWispButton, c);

		c.gridy++;
		c.insets = new Insets(8, 0, 4, 0);
		statusLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		content.add(statusLabel, c);

		c.gridy++;
		JLabel hintLabel = new JLabel("<html><body style='width: 180px'>Applies to new connections (login or world hop).</body></html>");
		hintLabel.setForeground(ColorScheme.MEDIUM_GRAY_COLOR);
		content.add(hintLabel, c);

		add(content, BorderLayout.NORTH);
		refreshAdapters();
	}

	public void refreshAdapters()
	{
		updating = true;
		try
		{
			adapterCombo.removeAllItems();
			List<AdapterInfo> adapters = LocalSocksProxy.listAvailableAdapters();
			String preferred = config.preferredAdapter();
			AdapterInfo toSelect = adapters.get(0);

			for (AdapterInfo info : adapters)
			{
				adapterCombo.addItem(info);
				if (info.getName().equals(preferred))
				{
					toSelect = info;
				}
			}

			adapterCombo.setSelectedItem(toSelect);
			applyAdapter(toSelect);
		}
		finally
		{
			updating = false;
		}
	}

	private void onAdapterSelected()
	{
		AdapterInfo selected = (AdapterInfo) adapterCombo.getSelectedItem();
		if (selected == null)
		{
			return;
		}
		config.setPreferredAdapter(selected.getName());
		applyAdapter(selected);
	}

	private void connectWisp(String rawUrl)
	{
		String url = rawUrl == null ? "" : rawUrl.trim();
		config.setWispServerUrl(url);
		statusLabel.setText(url.isEmpty() ? "Disconnecting Wisp..." : "Connecting to Wisp...");

		CompletableFuture.runAsync(() -> {
			try
			{
				LocalSocksProxy.getInstance().setWispServer(url);
				SwingUtilities.invokeLater(() -> {
					AdapterInfo selected = (AdapterInfo) adapterCombo.getSelectedItem();
					if (selected != null)
					{
						updateStatus(selected);
					}
				});
			}
			catch (Exception ex)
			{
				SwingUtilities.invokeLater(() ->
					statusLabel.setText("<html>Wisp error:<br/>" + ex.getMessage() + "</html>")
				);
			}
		});
	}

	private void applyAdapter(AdapterInfo info)
	{
		LocalSocksProxy.getInstance().setBindAdapter(info);
		updateStatus(info);
	}

	private void updateStatus(AdapterInfo info)
	{
		LocalSocksProxy proxy = LocalSocksProxy.getInstance();
		InetAddress addr = info.getAddress();

		if (!proxy.isRunning())
		{
			statusLabel.setText("<html>Status: Proxy inactive<br/>Launch via run-client.bat</html>");
		}
		else if (proxy.isWispConnected())
		{
			statusLabel.setText("<html>Mode: Wisp Tunnel<br/>Server: " + proxy.getWispUrl() + "</html>");
		}
		else if (addr == null)
		{
			statusLabel.setText("<html>Active: System Default<br/>Bridge: 127.0.0.1:" + proxy.getPort() + "</html>");
		}
		else
		{
			statusLabel.setText("<html>Active: " + info.getName() + "<br/>IP: " + addr.getHostAddress() + "</html>");
		}
	}
}
