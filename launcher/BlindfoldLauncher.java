import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Standalone Java 11+ pre-launcher that prompts for the network adapter / Wisp server
 * and starts a local dual SOCKS5 + HTTP CONNECT proxy BEFORE gradlew.bat runs,
 * ensuring Gradle wrapper, dependency downloads, and RuneLite all route through Wisp.
 */
public class BlindfoldLauncher
{
	private static final String APP_TITLE = "Google Chrome";
	private static final String[] WISP_PRESETS = {
		"wss://consumer-monkhood-humility.ngrok-free.dev/",
		"wss://unkernel-home.pages.dev/wisp/",
		""
	};

	private static class AdapterInfo
	{
		final String name;
		final String displayName;
		final InetAddress address;

		AdapterInfo(String name, String displayName, InetAddress address)
		{
			this.name = name;
			this.displayName = displayName;
			this.address = address;
		}

		@Override
		public String toString()
		{
			if (address == null)
			{
				return displayName;
			}
			return displayName + " (" + address.getHostAddress() + ")";
		}
	}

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
		File projectDir = new File("").getAbsoluteFile();
		List<Image> chromeIcons = Arrays.asList(
			createChromeIcon(projectDir, 16),
			createChromeIcon(projectDir, 24),
			createChromeIcon(projectDir, 32),
			createChromeIcon(projectDir, 48),
			createChromeIcon(projectDir, 64),
			createChromeIcon(projectDir, 128)
		);

		PreProxy proxy = new PreProxy();
		proxy.start();

		LaunchChoice chosen;
		while (true)
		{
			chosen = promptForConnection(chromeIcons);
			if (chosen == null)
			{
				proxy.close();
				System.exit(0);
				return;
			}

			proxy.setBindAddress(chosen.adapter != null ? chosen.adapter.address : null);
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

		int port = proxy.getPort();
		String proxyProps = String.format(
			"-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=%d "
				+ "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=%d "
				+ "-DsocksProxyHost=127.0.0.1 -DsocksProxyPort=%d",
			port, port, port
		);

		File logFile = new File(projectDir, "portable-home/.runelite/logs/launcher.log");
		if (logFile.getParentFile() != null)
		{
			logFile.getParentFile().mkdirs();
		}

		ProcessBuilder pb = new ProcessBuilder(
			"cmd.exe", "/c", "gradlew.bat", "--no-daemon",
			"-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=" + port,
			"-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=" + port,
			"-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=" + port,
			"run"
		);
		pb.directory(projectDir);
		pb.redirectErrorStream(true);
		pb.redirectOutput(logFile);

		Map<String, String> env = pb.environment();
		File bundledJdk = new File(projectDir, "jdk");
		if (new File(bundledJdk, "bin/java.exe").isFile())
		{
			env.put("JAVA_HOME", bundledJdk.getAbsolutePath());
			String oldPath = env.getOrDefault("PATH", "");
			env.put("PATH", new File(bundledJdk, "bin").getAbsolutePath() + File.pathSeparator + oldPath);
		}

		String httpProxyUrl = "http://127.0.0.1:" + port;
		env.put("HTTP_PROXY", httpProxyUrl);
		env.put("HTTPS_PROXY", httpProxyUrl);
		env.put("http_proxy", httpProxyUrl);
		env.put("https_proxy", httpProxyUrl);
		env.put("NO_PROXY", "localhost,127.0.0.1");
		env.put("no_proxy", "localhost,127.0.0.1");
		env.put("GRADLE_OPTS", mergeOpts(env.get("GRADLE_OPTS"), proxyProps));
		env.put("JAVA_OPTS", mergeOpts(env.get("JAVA_OPTS"), proxyProps));
		env.put("BLINDFOLD_WISP_URL", chosen.wispUrl);
		env.put("BLINDFOLD_ADAPTER", chosen.adapter != null ? chosen.adapter.name : "auto");

		try
		{
			Process proc = pb.start();
			int exitCode = proc.waitFor();
			proxy.close();
			if (exitCode != 0)
			{
				JOptionPane.showMessageDialog(
					null,
					"Client exited with code " + exitCode + ".\nSee " + logFile.getAbsolutePath(),
					APP_TITLE,
					JOptionPane.ERROR_MESSAGE
				);
			}
			System.exit(exitCode);
		}
		catch (Exception e)
		{
			proxy.close();
			JOptionPane.showMessageDialog(
				null,
				"Failed to start gradlew.bat:\n" + e.getMessage(),
				APP_TITLE,
				JOptionPane.ERROR_MESSAGE
			);
			System.exit(1);
		}
	}

	private static String mergeOpts(String existing, String added)
	{
		if (existing == null || existing.trim().isEmpty())
		{
			return added;
		}
		return existing.trim() + " " + added;
	}

	private static List<AdapterInfo> listAvailableAdapters()
	{
		List<AdapterInfo> adapters = new ArrayList<>();
		adapters.add(new AdapterInfo("auto", "System Default (Auto)", null));

		try
		{
			for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces()))
			{
				if (!nif.isUp() || nif.isLoopback() || nif.isVirtual())
				{
					continue;
				}
				for (InetAddress addr : Collections.list(nif.getInetAddresses()))
				{
					if (addr instanceof Inet4Address && !addr.isLoopbackAddress())
					{
						adapters.add(new AdapterInfo(nif.getName(), nif.getDisplayName(), addr));
						break;
					}
				}
			}
		}
		catch (IOException ignored)
		{
		}

		return adapters;
	}

	private static LaunchChoice promptForConnection(List<Image> icons) throws Exception
	{
		List<AdapterInfo> adapters = listAvailableAdapters();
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
						String exitIp = JdkWispClient.testExitIp(url);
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

	private static String getComboText(JComboBox<String> combo)
	{
		Object editorVal = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
		return editorVal == null ? "" : editorVal.toString().trim();
	}

	private static Image createChromeIcon(File projectDir, int size)
	{
		File iconFile = new File(projectDir, "src/test/resources/chrome.png");
		if (iconFile.isFile())
		{
			try
			{
				BufferedImage src = ImageIO.read(iconFile);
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
			catch (Exception ignored)
			{
			}
		}
		return new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
	}

	/**
	 * Local dual-protocol proxy (SOCKS5 + HTTP CONNECT) backed by JdkWispClient or a bound local adapter.
	 */
	private static class PreProxy
	{
		private ServerSocket serverSocket;
		private ExecutorService executor;
		private volatile boolean running;
		private volatile InetAddress bindAddress;
		private volatile JdkWispClient wispClient;

		synchronized void start() throws IOException
		{
			if (running)
			{
				return;
			}
			serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
			running = true;
			executor = Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r, "PreProxy-Worker");
				t.setDaemon(true);
				return t;
			});
			Thread acceptThread = new Thread(this::acceptLoop, "PreProxy-Accept");
			acceptThread.setDaemon(true);
			acceptThread.start();
		}

		int getPort()
		{
			return serverSocket != null ? serverSocket.getLocalPort() : -1;
		}

		void setBindAddress(InetAddress addr)
		{
			this.bindAddress = addr;
		}

		synchronized void setWispServer(String url) throws IOException
		{
			if (wispClient != null)
			{
				wispClient.close();
				wispClient = null;
			}
			String trimmed = url == null ? "" : url.trim();
			if (trimmed.isEmpty())
			{
				return;
			}
			JdkWispClient next = new JdkWispClient(trimmed);
			next.connect();
			this.wispClient = next;
		}

		synchronized void close()
		{
			running = false;
			if (wispClient != null)
			{
				wispClient.close();
				wispClient = null;
			}
			if (serverSocket != null)
			{
				try
				{
					serverSocket.close();
				}
				catch (IOException ignored)
				{
				}
			}
			if (executor != null)
			{
				executor.shutdownNow();
			}
		}

		private void acceptLoop()
		{
			while (running && serverSocket != null && !serverSocket.isClosed())
			{
				try
				{
					Socket client = serverSocket.accept();
					executor.submit(() -> handleClient(client));
				}
				catch (IOException ignored)
				{
				}
			}
		}

		private void handleClient(Socket client)
		{
			try
			{
				client.setSoTimeout(30_000);
				BufferedInputStream bis = new BufferedInputStream(client.getInputStream());
				bis.mark(1);
				int firstByte = bis.read();
				if (firstByte == -1)
				{
					closeQuietly(client);
					return;
				}
				bis.reset();

				if (firstByte == 0x05)
				{
					handleSocks5(client, bis);
				}
				else
				{
					handleHttpProxy(client, bis);
				}
			}
			catch (IOException e)
			{
				closeQuietly(client);
			}
		}

		private void handleSocks5(Socket client, InputStream rawIn) throws IOException
		{
			DataInputStream in = new DataInputStream(rawIn);
			OutputStream out = client.getOutputStream();

			int ver = in.readUnsignedByte();
			if (ver != 0x05)
			{
				closeQuietly(client);
				return;
			}
			int nMethods = in.readUnsignedByte();
			byte[] methods = new byte[nMethods];
			in.readFully(methods);
			out.write(new byte[]{0x05, 0x00});
			out.flush();

			int reqVer = in.readUnsignedByte();
			int cmd = in.readUnsignedByte();
			in.readUnsignedByte();
			int atyp = in.readUnsignedByte();

			if (reqVer != 0x05 || cmd != 0x01)
			{
				sendSocksReply(out, (byte) 0x07);
				closeQuietly(client);
				return;
			}

			String host;
			int port;
			if (atyp == 0x01)
			{
				byte[] addr = new byte[4];
				in.readFully(addr);
				port = in.readUnsignedShort();
				host = InetAddress.getByAddress(addr).getHostAddress();
			}
			else if (atyp == 0x03)
			{
				int len = in.readUnsignedByte();
				byte[] domainBytes = new byte[len];
				in.readFully(domainBytes);
				host = new String(domainBytes, StandardCharsets.UTF_8);
				port = in.readUnsignedShort();
			}
			else if (atyp == 0x04)
			{
				byte[] addr = new byte[16];
				in.readFully(addr);
				port = in.readUnsignedShort();
				host = InetAddress.getByAddress(addr).getHostAddress();
			}
			else
			{
				sendSocksReply(out, (byte) 0x08);
				closeQuietly(client);
				return;
			}

			tunnelToTarget(client, rawIn, out, host, port, () -> sendSocksReply(out, (byte) 0x00), null);
		}

		private void handleHttpProxy(Socket client, InputStream rawIn) throws IOException
		{
			OutputStream out = client.getOutputStream();
			String requestLine = readLine(rawIn);
			if (requestLine == null || requestLine.isEmpty())
			{
				closeQuietly(client);
				return;
			}

			String[] parts = requestLine.split(" ");
			if (parts.length < 3)
			{
				closeQuietly(client);
				return;
			}
			String method = parts[0];
			String target = parts[1];

			List<String> headers = new ArrayList<>();
			String line;
			while ((line = readLine(rawIn)) != null && !line.isEmpty())
			{
				headers.add(line);
			}

			if ("CONNECT".equalsIgnoreCase(method))
			{
				int colon = target.lastIndexOf(':');
				String host = colon > 0 ? target.substring(0, colon) : target;
				int port = colon > 0 ? Integer.parseInt(target.substring(colon + 1)) : 443;
				if (host.startsWith("[") && host.endsWith("]"))
				{
					host = host.substring(1, host.length() - 1);
				}

				tunnelToTarget(client, rawIn, out, host, port, () -> {
					out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
					out.flush();
				}, null);
			}
			else
			{
				URI uri = URI.create(target);
				String host = uri.getHost();
				int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
				if (host == null)
				{
					closeQuietly(client);
					return;
				}
				String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
				if (uri.getRawQuery() != null)
				{
					path += "?" + uri.getRawQuery();
				}

				StringBuilder reqBuilder = new StringBuilder();
				reqBuilder.append(method).append(' ').append(path).append(' ').append(parts[2]).append("\r\n");
				for (String h : headers)
				{
					if (!h.regionMatches(true, 0, "Proxy-Connection:", 0, 17))
					{
						reqBuilder.append(h).append("\r\n");
					}
				}
				reqBuilder.append("\r\n");
				byte[] initialBytes = reqBuilder.toString().getBytes(StandardCharsets.US_ASCII);

				tunnelToTarget(client, rawIn, out, host, port, null, initialBytes);
			}
		}

		@FunctionalInterface
		private interface EstablishedCallback
		{
			void onEstablished() throws IOException;
		}

		private void tunnelToTarget(
			Socket client,
			InputStream rawIn,
			OutputStream out,
			String host,
			int port,
			EstablishedCallback onEstablished,
			byte[] initialPayload
		) throws IOException
		{
			JdkWispClient wisp = this.wispClient;
			if (wisp != null)
			{
				JdkWispClient.WispStream stream = wisp.openTcpStream(host, port, client);
				client.setSoTimeout(0);
				if (onEstablished != null)
				{
					onEstablished.onEstablished();
				}
				if (initialPayload != null && initialPayload.length > 0)
				{
					wisp.sendData(stream, initialPayload, initialPayload.length);
				}
				wisp.relayFromLocal(stream, rawIn);
				return;
			}

			Socket outbound = new Socket(Proxy.NO_PROXY);
			InetAddress local = this.bindAddress;
			if (local != null)
			{
				outbound.bind(new InetSocketAddress(local, 0));
			}
			outbound.connect(new InetSocketAddress(host, port), 10_000);
			client.setSoTimeout(0);
			if (onEstablished != null)
			{
				onEstablished.onEstablished();
			}
			if (initialPayload != null && initialPayload.length > 0)
			{
				outbound.getOutputStream().write(initialPayload);
				outbound.getOutputStream().flush();
			}

			executor.submit(() -> relay(rawIn, outbound, client));
			relay(outbound.getInputStream(), out, outbound, client);
		}

		private static String readLine(InputStream in) throws IOException
		{
			ByteArrayOutputStream buf = new ByteArrayOutputStream();
			int b;
			while ((b = in.read()) != -1)
			{
				if (b == '\n')
				{
					break;
				}
				if (b != '\r')
				{
					buf.write(b);
				}
			}
			if (b == -1 && buf.size() == 0)
			{
				return null;
			}
			return buf.toString(StandardCharsets.US_ASCII);
		}

		private static void sendSocksReply(OutputStream out, byte rep) throws IOException
		{
			out.write(new byte[]{0x05, rep, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
			out.flush();
		}

		private static void relay(InputStream in, Socket dst, Socket src)
		{
			try
			{
				relay(in, dst.getOutputStream(), src, dst);
			}
			catch (IOException ignored)
			{
				closeQuietly(src);
				closeQuietly(dst);
			}
		}

		private static void relay(InputStream in, OutputStream out, Socket s1, Socket s2)
		{
			byte[] buffer = new byte[8192];
			try
			{
				int read;
				while ((read = in.read(buffer)) != -1)
				{
					out.write(buffer, 0, read);
					out.flush();
				}
			}
			catch (IOException ignored)
			{
			}
			finally
			{
				closeQuietly(s1);
				closeQuietly(s2);
			}
		}

		private static void closeQuietly(Socket socket)
		{
			if (socket != null)
			{
				try
				{
					socket.close();
				}
				catch (IOException ignored)
				{
				}
			}
		}
	}

	/**
	 * Zero-dependency Wisp v1 WebSocket multiplexer using JDK 11+ java.net.http.WebSocket.
	 */
	private static class JdkWispClient
	{
		private static final byte PKT_CONNECT = 0x01;
		private static final byte PKT_DATA = 0x02;
		private static final byte PKT_CONTINUE = 0x03;
		private static final byte PKT_CLOSE = 0x04;
		private static final byte STREAM_TCP = 0x01;
		private static final byte CLOSE_VOLUNTARY = 0x02;
		private static final int DEFAULT_INITIAL_BUFFER = 127;
		private static final int DATA_CHUNK_SIZE = 16384;

		private final String url;
		private final HttpClient httpClient;
		private final AtomicInteger nextStreamId = new AtomicInteger(1);
		private final Map<Integer, WispStream> streams = new ConcurrentHashMap<>();
		private final Object sendLock = new Object();

		private volatile WebSocket webSocket;
		private volatile boolean connected;
		private volatile int initialBuffer = DEFAULT_INITIAL_BUFFER;

		JdkWispClient(String url)
		{
			this.url = url;
			this.httpClient = HttpClient.newBuilder()
				.proxy(HttpClient.Builder.NO_PROXY)
				.connectTimeout(java.time.Duration.ofSeconds(10))
				.build();
		}

		boolean isConnected()
		{
			return connected && webSocket != null;
		}

		synchronized void connect() throws IOException
		{
			if (isConnected())
			{
				return;
			}
			CompletableFuture<Void> openFuture = new CompletableFuture<>();
			try
			{
				WebSocket ws = httpClient.newWebSocketBuilder()
					.connectTimeout(java.time.Duration.ofSeconds(15))
					.buildAsync(URI.create(url), new WsListener(openFuture))
					.get(15, TimeUnit.SECONDS);
				this.webSocket = ws;
				openFuture.get(15, TimeUnit.SECONDS);
				this.connected = true;
			}
			catch (Exception e)
			{
				this.connected = false;
				this.webSocket = null;
				String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
				throw new IOException("Failed to connect to Wisp server (" + url + "): " + msg, e);
			}
		}

		synchronized void close()
		{
			connected = false;
			WebSocket ws = this.webSocket;
			this.webSocket = null;

			for (WispStream stream : streams.values())
			{
				stream.closeLocal(0);
			}
			streams.clear();

			if (ws != null)
			{
				try
				{
					ws.sendClose(WebSocket.NORMAL_CLOSURE, "Client closing");
				}
				catch (Exception ignored)
				{
				}
			}
		}

		static String testExitIp(String wispUrl) throws IOException
		{
			String trimmed = wispUrl == null ? "" : wispUrl.trim();
			if (trimmed.isEmpty())
			{
				throw new IOException("Enter a Wisp Server URL first.");
			}

			JdkWispClient client = new JdkWispClient(trimmed);
			try
			{
				client.connect();
				CompletableFuture<String> ipFuture = client.fetchIpViaWisp();
				return ipFuture.get(15, TimeUnit.SECONDS);
			}
			catch (IOException e)
			{
				throw e;
			}
			catch (TimeoutException e)
			{
				throw new IOException("Timed out waiting for response from Wisp server", e);
			}
			catch (Exception e)
			{
				String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
				throw new IOException(msg != null ? msg : e.getClass().getSimpleName(), e);
			}
			finally
			{
				client.close();
			}
		}

		private CompletableFuture<String> fetchIpViaWisp() throws IOException
		{
			int streamId = nextStreamId.getAndIncrement();
			CompletableFuture<String> result = new CompletableFuture<>();
			ByteArrayOutputStream responseBuf = new ByteArrayOutputStream();

			WispStream stream = new WispStream(streamId, null, initialBuffer)
			{
				@Override
				void onData(byte[] payload)
				{
					try
					{
						responseBuf.write(payload);
						String raw = responseBuf.toString(StandardCharsets.UTF_8);
						int bodyIdx = raw.indexOf("\r\n\r\n");
						if (bodyIdx >= 0)
						{
							String body = raw.substring(bodyIdx + 4).trim();
							if (!body.isEmpty() && (body.contains(".") || body.contains(":")))
							{
								result.complete(body);
							}
						}
					}
					catch (IOException ignored)
					{
					}
				}

				@Override
				void closeLocal(int reason)
				{
					super.closeLocal(reason);
					if (result.isDone())
					{
						return;
					}
					String raw = responseBuf.toString(StandardCharsets.UTF_8);
					int bodyIdx = raw.indexOf("\r\n\r\n");
					String body = bodyIdx >= 0 ? raw.substring(bodyIdx + 4).trim() : raw.trim();
					if (!body.isEmpty())
					{
						result.complete(body);
					}
					else
					{
						result.completeExceptionally(new IOException("Wisp stream closed (reason 0x" + Integer.toHexString(reason) + ")"));
					}
				}
			};
			streams.put(streamId, stream);

			byte[] hostBytes = "api.ipify.org".getBytes(StandardCharsets.UTF_8);
			ByteBuffer connectPkt = ByteBuffer.allocate(5 + 1 + 2 + hostBytes.length).order(ByteOrder.LITTLE_ENDIAN);
			connectPkt.put(PKT_CONNECT);
			connectPkt.putInt(streamId);
			connectPkt.put(STREAM_TCP);
			connectPkt.putShort((short) 80);
			connectPkt.put(hostBytes);
			sendBinary(connectPkt.array());

			byte[] httpReq = "GET / HTTP/1.0\r\nHost: api.ipify.org\r\nConnection: close\r\n\r\n"
				.getBytes(StandardCharsets.US_ASCII);
			ByteBuffer dataPkt = ByteBuffer.allocate(5 + httpReq.length).order(ByteOrder.LITTLE_ENDIAN);
			dataPkt.put(PKT_DATA);
			dataPkt.putInt(streamId);
			dataPkt.put(httpReq);
			sendBinary(dataPkt.array());

			return result;
		}

		WispStream openTcpStream(String host, int port, Socket localSocket) throws IOException
		{
			if (!isConnected())
			{
				connect();
			}

			int streamId = nextStreamId.getAndIncrement();
			if (streamId <= 0)
			{
				nextStreamId.set(1);
				streamId = nextStreamId.getAndIncrement();
			}

			WispStream stream = new WispStream(streamId, localSocket, initialBuffer);
			streams.put(streamId, stream);

			byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
			ByteBuffer pkt = ByteBuffer.allocate(5 + 1 + 2 + hostBytes.length).order(ByteOrder.LITTLE_ENDIAN);
			pkt.put(PKT_CONNECT);
			pkt.putInt(streamId);
			pkt.put(STREAM_TCP);
			pkt.putShort((short) (port & 0xFFFF));
			pkt.put(hostBytes);

			sendBinary(pkt.array());
			return stream;
		}

		void sendData(WispStream stream, byte[] data, int len) throws IOException
		{
			stream.waitForWindow();
			if (stream.closed)
			{
				return;
			}
			ByteBuffer pkt = ByteBuffer.allocate(5 + len).order(ByteOrder.LITTLE_ENDIAN);
			pkt.put(PKT_DATA);
			pkt.putInt(stream.streamId);
			pkt.put(data, 0, len);
			sendBinary(pkt.array());
		}

		void relayFromLocal(WispStream stream, InputStream in)
		{
			byte[] buffer = new byte[DATA_CHUNK_SIZE];
			try
			{
				int read;
				while (!stream.closed && (read = in.read(buffer)) != -1)
				{
					sendData(stream, buffer, read);
				}
			}
			catch (IOException ignored)
			{
			}
			finally
			{
				closeStream(stream.streamId, true, CLOSE_VOLUNTARY & 0xFF);
			}
		}

		private void sendBinary(byte[] bytes) throws IOException
		{
			synchronized (sendLock)
			{
				WebSocket ws = this.webSocket;
				if (ws == null || !connected)
				{
					throw new IOException("Wisp WebSocket is not connected");
				}
				try
				{
					ws.sendBinary(ByteBuffer.wrap(bytes), true).get(15, TimeUnit.SECONDS);
				}
				catch (Exception e)
				{
					throw new IOException("Wisp WebSocket send failed: " + e.getMessage(), e);
				}
			}
		}

		private void closeStream(int streamId, boolean sendClosePacket, int reason)
		{
			WispStream stream = streams.remove(streamId);
			if (stream == null)
			{
				return;
			}
			stream.closeLocal(reason);
			if (sendClosePacket && isConnected())
			{
				ByteBuffer pkt = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN);
				pkt.put(PKT_CLOSE);
				pkt.putInt(streamId);
				pkt.put(CLOSE_VOLUNTARY);
				try
				{
					sendBinary(pkt.array());
				}
				catch (IOException ignored)
				{
				}
			}
		}

		private void handlePacket(byte[] raw)
		{
			if (raw.length < 5)
			{
				return;
			}
			ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
			byte type = buf.get();
			int streamId = buf.getInt();

			switch (type)
			{
				case PKT_DATA:
				{
					WispStream stream = streams.get(streamId);
					if (stream == null || stream.closed)
					{
						return;
					}
					byte[] payload = new byte[buf.remaining()];
					buf.get(payload);
					try
					{
						stream.onData(payload);
					}
					catch (IOException e)
					{
						closeStream(streamId, true, CLOSE_VOLUNTARY & 0xFF);
					}
					break;
				}
				case PKT_CONTINUE:
				{
					if (buf.remaining() < 4)
					{
						return;
					}
					int remaining = buf.getInt();
					if (streamId == 0)
					{
						if (remaining > 0)
						{
							initialBuffer = remaining;
						}
						return;
					}
					WispStream stream = streams.get(streamId);
					if (stream != null)
					{
						stream.updateWindow(remaining);
					}
					break;
				}
				case PKT_CLOSE:
				{
					int reason = buf.hasRemaining() ? (buf.get() & 0xFF) : 0x01;
					if (streamId == 0)
					{
						close();
					}
					else
					{
						closeStream(streamId, false, reason);
					}
					break;
				}
				default:
					break;
			}
		}

		private static class WispStream
		{
			final int streamId;
			final Socket localSocket;
			private final Object windowLock = new Object();
			private int sendWindow;
			volatile boolean closed;

			WispStream(int streamId, Socket localSocket, int initialWindow)
			{
				this.streamId = streamId;
				this.localSocket = localSocket;
				this.sendWindow = Math.max(1, initialWindow);
			}

			void waitForWindow()
			{
				synchronized (windowLock)
				{
					while (sendWindow <= 0 && !closed)
					{
						try
						{
							windowLock.wait(250);
						}
						catch (InterruptedException e)
						{
							Thread.currentThread().interrupt();
							closed = true;
							return;
						}
					}
					if (!closed)
					{
						sendWindow--;
					}
				}
			}

			void updateWindow(int remaining)
			{
				synchronized (windowLock)
				{
					this.sendWindow = remaining;
					windowLock.notifyAll();
				}
			}

			void onData(byte[] payload) throws IOException
			{
				if (localSocket != null)
				{
					OutputStream out = localSocket.getOutputStream();
					out.write(payload);
					out.flush();
				}
			}

			void closeLocal(int reason)
			{
				closed = true;
				synchronized (windowLock)
				{
					windowLock.notifyAll();
				}
				if (localSocket != null)
				{
					try
					{
						localSocket.close();
					}
					catch (IOException ignored)
					{
					}
				}
			}
		}

		private class WsListener implements WebSocket.Listener
		{
			private final CompletableFuture<Void> openFuture;
			private final ByteArrayOutputStream frameBuf = new ByteArrayOutputStream();

			WsListener(CompletableFuture<Void> openFuture)
			{
				this.openFuture = openFuture;
			}

			@Override
			public void onOpen(WebSocket webSocket)
			{
				openFuture.complete(null);
				webSocket.request(1);
			}

			@Override
			public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last)
			{
				byte[] chunk = new byte[data.remaining()];
				data.get(chunk);
				try
				{
					frameBuf.write(chunk);
				}
				catch (IOException ignored)
				{
				}
				if (last)
				{
					byte[] full = frameBuf.toByteArray();
					frameBuf.reset();
					handlePacket(full);
				}
				webSocket.request(1);
				return null;
			}

			@Override
			public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason)
			{
				if (!openFuture.isDone())
				{
					openFuture.completeExceptionally(new IOException("WebSocket closed: " + reason));
				}
				close();
				return null;
			}

			@Override
			public void onError(WebSocket webSocket, Throwable error)
			{
				if (!openFuture.isDone())
				{
					openFuture.completeExceptionally(error);
				}
				close();
			}
		}
	}
}
