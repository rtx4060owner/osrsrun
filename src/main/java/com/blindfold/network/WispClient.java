package com.blindfold.network;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Proxy;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Wisp v1 WebSocket multiplexer client for tunneling TCP streams over a Wisp server.
 */
@Slf4j
public class WispClient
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
	private final OkHttpClient httpClient;
	private final AtomicInteger nextStreamId = new AtomicInteger(1);
	private final Map<Integer, WispStream> streams = new ConcurrentHashMap<>();

	private volatile WebSocket webSocket;
	private volatile boolean connected;
	private volatile int initialBuffer = DEFAULT_INITIAL_BUFFER;

	public WispClient(String url)
	{
		this.url = url;
		this.httpClient = new OkHttpClient.Builder()
			.proxy(Proxy.NO_PROXY)
			.connectTimeout(10, TimeUnit.SECONDS)
			.readTimeout(0, TimeUnit.MILLISECONDS)
			.build();
	}

	public String getUrl()
	{
		return url;
	}

	public boolean isConnected()
	{
		return connected && webSocket != null;
	}

	public synchronized void connect() throws IOException
	{
		if (isConnected())
		{
			return;
		}
		CompletableFuture<Void> openFuture = new CompletableFuture<>();
		Request request = new Request.Builder().url(url).build();
		this.webSocket = httpClient.newWebSocket(request, new Listener(openFuture));

		try
		{
			openFuture.get(15, TimeUnit.SECONDS);
			this.connected = true;
			log.info("Connected to Wisp server: {}", url);
		}
		catch (Exception e)
		{
			this.connected = false;
			this.webSocket = null;
			String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
			throw new IOException("Failed to connect to Wisp server (" + url + "): " + msg, e);
		}
	}

	public synchronized void close()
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
				ws.close(1000, "Client closing");
			}
			catch (Exception ignored)
			{
			}
		}
	}

	public static String testExitIp(String wispUrl) throws IOException
	{
		String trimmed = wispUrl == null ? "" : wispUrl.trim();
		if (trimmed.isEmpty())
		{
			throw new IOException("Enter a Wisp Server URL first.");
		}

		WispClient client = new WispClient(trimmed);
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
					result.completeExceptionally(new IOException(describeCloseReason(reason)));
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

	public WispStream openTcpStream(String host, int port, Socket localSocket) throws IOException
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

	public void sendData(WispStream stream, byte[] data, int len) throws IOException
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

	public void relayFromLocal(WispStream stream)
	{
		try
		{
			relayFromLocal(stream, stream.localSocket.getInputStream());
		}
		catch (IOException ignored)
		{
			closeStream(stream.streamId, true, CLOSE_VOLUNTARY & 0xFF);
		}
	}

	public void relayFromLocal(WispStream stream, InputStream in)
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
		WebSocket ws = this.webSocket;
		if (ws == null || !connected)
		{
			throw new IOException("Wisp WebSocket is not connected");
		}
		if (!ws.send(ByteString.of(bytes)))
		{
			throw new IOException("Wisp WebSocket send queue closed/full");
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
		log.debug("Wisp recv packet type={} streamId={} len={}", type, streamId, buf.remaining());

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

	private static String describeCloseReason(int reason)
	{
		switch (reason)
		{
			case 0x41:
				return "Wisp server rejected stream info (0x41)";
			case 0x42:
				return "Wisp server could not reach destination host (0x42)";
			case 0x43:
				return "Wisp destination connection timed out (0x43)";
			case 0x44:
				return "Wisp destination connection refused (0x44)";
			case 0x48:
				return "Wisp server blocked destination address/port (0x48)";
			case 0x49:
				return "Wisp server throttled connection (0x49)";
			default:
				return String.format("Wisp stream closed (reason 0x%02x)", reason);
		}
	}

	public static class WispStream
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

	private class Listener extends WebSocketListener
	{
		private final CompletableFuture<Void> openFuture;

		Listener(CompletableFuture<Void> openFuture)
		{
			this.openFuture = openFuture;
		}

		@Override
		public void onOpen(WebSocket webSocket, Response response)
		{
			openFuture.complete(null);
		}

		@Override
		public void onMessage(WebSocket webSocket, ByteString bytes)
		{
			handlePacket(bytes.toByteArray());
		}

		@Override
		public void onClosed(WebSocket webSocket, int code, String reason)
		{
			log.info("Wisp WebSocket closed ({}): {}", code, reason);
			if (!openFuture.isDone())
			{
				openFuture.completeExceptionally(new IOException("WebSocket closed: " + reason));
			}
			close();
		}

		@Override
		public void onFailure(WebSocket webSocket, Throwable t, Response response)
		{
			log.debug("Wisp WebSocket failure: {}", t.getMessage());
			if (!openFuture.isDone())
			{
				openFuture.completeExceptionally(t);
			}
			close();
		}
	}
}
