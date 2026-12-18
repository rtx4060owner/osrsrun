package com.blindfold.network;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;

/**
 * Lightweight local SOCKS5 proxy that binds outbound TCP connections to a chosen local network adapter.
 */
@Slf4j
public class LocalSocksProxy
{
	private static final LocalSocksProxy INSTANCE = new LocalSocksProxy();

	private ServerSocket serverSocket;
	private ExecutorService executor;
	private volatile boolean running;
	private volatile InetAddress bindAddress;
	private volatile String bindAdapterName = "auto";
	private volatile WispClient wispClient;
	private volatile String wispUrl = "";

	@Value
	public static class AdapterInfo
	{
		String name;
		String displayName;
		InetAddress address;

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

	private LocalSocksProxy()
	{
	}

	public static LocalSocksProxy getInstance()
	{
		return INSTANCE;
	}

	public synchronized void start() throws IOException
	{
		if (running)
		{
			return;
		}

		serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
		running = true;
		executor = Executors.newCachedThreadPool(r -> {
			Thread t = new Thread(r, "LocalSocksProxy-Worker");
			t.setDaemon(true);
			return t;
		});

		Thread acceptThread = new Thread(this::acceptLoop, "LocalSocksProxy-Accept");
		acceptThread.setDaemon(true);
		acceptThread.start();

		log.info("Local SOCKS5 adapter proxy listening on 127.0.0.1:{}", serverSocket.getLocalPort());
	}

	public int getPort()
	{
		return serverSocket != null ? serverSocket.getLocalPort() : -1;
	}

	public boolean isRunning()
	{
		return running;
	}

	public InetAddress getBindAddress()
	{
		return bindAddress;
	}

	public String getBindAdapterName()
	{
		return bindAdapterName;
	}

	public void setBindAdapter(AdapterInfo info)
	{
		if (info == null)
		{
			setBindAddress(null);
			this.bindAdapterName = "auto";
			return;
		}
		this.bindAdapterName = info.getName();
		setBindAddress(info.getAddress());
	}

	public void setBindAddress(InetAddress bindAddress)
	{
		this.bindAddress = bindAddress;
		log.info("Outbound network adapter set to: {}", bindAddress != null ? bindAddress.getHostAddress() : "System Default");
	}

	public String getWispUrl()
	{
		return wispUrl;
	}

	public boolean isWispConnected()
	{
		WispClient client = this.wispClient;
		return client != null && client.isConnected();
	}

	public synchronized void setWispServer(String url) throws IOException
	{
		String trimmed = url == null ? "" : url.trim();
		if (trimmed.isEmpty())
		{
			if (wispClient != null)
			{
				wispClient.close();
				wispClient = null;
			}
			wispUrl = "";
			log.info("Wisp server disabled (using direct adapter mode)");
			return;
		}

		if (wispClient != null && trimmed.equals(wispUrl) && wispClient.isConnected())
		{
			return;
		}

		if (wispClient != null)
		{
			wispClient.close();
			wispClient = null;
		}

		WispClient next = new WispClient(trimmed);
		next.connect();
		this.wispClient = next;
		this.wispUrl = trimmed;
	}

	public static List<AdapterInfo> listAvailableAdapters()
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
		catch (IOException e)
		{
			log.debug("Failed to enumerate network interfaces", e);
		}

		return adapters;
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
			catch (IOException e)
			{
				if (running)
				{
					log.debug("Accept error in LocalSocksProxy", e);
				}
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
			log.debug("Proxy connection closed/failed: {}", e.getMessage());
			closeQuietly(client);
		}
	}

	private void handleSocks5(Socket client, InputStream rawIn) throws IOException
	{
		DataInputStream in = new DataInputStream(rawIn);
		OutputStream out = client.getOutputStream();

		// Greeting: VER, NMETHODS, METHODS
		int ver = in.readUnsignedByte();
		if (ver != 0x05)
		{
			closeQuietly(client);
			return;
		}
		int nMethods = in.readUnsignedByte();
		byte[] methods = new byte[nMethods];
		in.readFully(methods);
		// Reply: VER=5, METHOD=0 (No authentication)
		out.write(new byte[]{0x05, 0x00});
		out.flush();

		// Request: VER, CMD, RSV, ATYP, DST.ADDR, DST.PORT
		int reqVer = in.readUnsignedByte();
		int cmd = in.readUnsignedByte();
		in.readUnsignedByte(); // RSV
		int atyp = in.readUnsignedByte();

		if (reqVer != 0x05 || cmd != 0x01)
		{
			sendReply(out, (byte) 0x07);
			closeQuietly(client);
			return;
		}

		TargetEndpoint target = readTargetAddress(in, atyp);
		if (target == null)
		{
			sendReply(out, (byte) 0x08);
			closeQuietly(client);
			return;
		}

		tunnelToTarget(client, rawIn, out, target.host, target.port, () -> sendReply(out, (byte) 0x00), null);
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
		WispClient wisp = this.wispClient;
		if (wisp != null)
		{
			WispClient.WispStream stream = wisp.openTcpStream(host, port, client);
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

		Socket outbound = null;
		try
		{
			outbound = new Socket(Proxy.NO_PROXY);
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

			final Socket finalOutbound = outbound;
			executor.submit(() -> relay(rawIn, finalOutbound, client));
			relay(finalOutbound.getInputStream(), out, finalOutbound, client);
		}
		catch (IOException e)
		{
			closeQuietly(outbound);
			throw e;
		}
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

	private static class TargetEndpoint
	{
		final String host;
		final int port;

		TargetEndpoint(String host, int port)
		{
			this.host = host;
			this.port = port;
		}
	}

	private static TargetEndpoint readTargetAddress(DataInputStream in, int atyp) throws IOException
	{
		if (atyp == 0x01)
		{
			byte[] addr = new byte[4];
			in.readFully(addr);
			int port = in.readUnsignedShort();
			return new TargetEndpoint(InetAddress.getByAddress(addr).getHostAddress(), port);
		}
		if (atyp == 0x03)
		{
			int len = in.readUnsignedByte();
			byte[] domainBytes = new byte[len];
			in.readFully(domainBytes);
			String domain = new String(domainBytes, StandardCharsets.UTF_8);
			int port = in.readUnsignedShort();
			return new TargetEndpoint(domain, port);
		}
		if (atyp == 0x04)
		{
			byte[] addr = new byte[16];
			in.readFully(addr);
			int port = in.readUnsignedShort();
			return new TargetEndpoint(InetAddress.getByAddress(addr).getHostAddress(), port);
		}
		return null;
	}

	private static void sendReply(OutputStream out, byte rep) throws IOException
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

	private static void relay(InputStream in, OutputStream out, Socket src, Socket dst)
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
			closeQuietly(src);
			closeQuietly(dst);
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
