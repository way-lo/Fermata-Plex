package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import android.net.Uri;
import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import me.aap.utils.log.Log;

/**
 * Minimal blocking Plex client. All methods must be called off the main thread.
 */
final class PlexApi {
	static final String PRODUCT = "Fermata Plex";
	private static final String PLEX_TV = "https://plex.tv";
	/** Connect timeout for server probes and media server requests. */
	private static final int CONNECT_TIMEOUT_MS = 5000;
	private static final int READ_TIMEOUT_MS = 30000;
	private static final ExecutorService probeExecutor = Executors.newCachedThreadPool();

	private PlexApi() {
	}

	static final class Pin {
		final long id;
		final String code;

		Pin(long id, String code) {
			this.id = id;
			this.code = code;
		}
	}

	static final class Server {
		final String id;
		final String name;
		final String accessToken;
		final boolean owned;
		final List<Connection> connections;

		Server(String id, String name, String accessToken, boolean owned, List<Connection> connections) {
			this.id = id;
			this.name = name;
			this.accessToken = accessToken;
			this.owned = owned;
			this.connections = connections;
		}
	}

	static final class Connection {
		final String uri;
		final boolean local;
		final boolean relay;

		Connection(String uri, boolean local, boolean relay) {
			this.uri = uri;
			this.local = local;
			this.relay = relay;
		}

		/** Lower is better: direct LAN, then direct remote, then relay. */
		int rank() {
			if (relay) return 2;
			return local ? 0 : 1;
		}
	}

	// ---- plex.tv account ----

	static Pin createPin(String clientId) throws IOException {
		JSONObject o = json(request("POST", PLEX_TV + "/api/v2/pins?strong=true", clientId, null,
				CONNECT_TIMEOUT_MS * 2));
		long id = o.optLong("id", -1);
		String code = o.optString("code", "");
		if ((id < 0) || code.isEmpty()) throw new IOException("Unexpected plex.tv PIN response");
		return new Pin(id, code);
	}

	static String authUrl(String clientId, String code) {
		return "https://app.plex.tv/auth#?clientID=" + Uri.encode(clientId)
				+ "&code=" + Uri.encode(code)
				+ "&context%5Bdevice%5D%5Bproduct%5D=" + Uri.encode(PRODUCT);
	}

	/** Returns the auth token once the user has signed in, otherwise null. */
	@Nullable
	static String checkPin(String clientId, long pinId) throws IOException {
		JSONObject o = json(request("GET", PLEX_TV + "/api/v2/pins/" + pinId, clientId, null,
				CONNECT_TIMEOUT_MS * 2));
		String t = o.optString("authToken", "");
		return (t.isEmpty() || "null".equals(t)) ? null : t;
	}

	static List<Server> servers(String clientId, String token) throws IOException {
		String body = request("GET", PLEX_TV + "/api/v2/resources?includeHttps=1&includeRelay=1",
				clientId, token, CONNECT_TIMEOUT_MS * 2);
		JSONArray a;
		try {
			a = new JSONArray(body);
		} catch (Exception ex) {
			throw new IOException("Unexpected plex.tv response", ex);
		}

		List<Server> servers = new ArrayList<>(a.length());
		for (int i = 0; i < a.length(); i++) {
			JSONObject r = a.optJSONObject(i);
			if (r == null) continue;
			if (!r.optString("provides", "").contains("server")) continue;
			// Skip servers plex.tv reports as offline: probing them only stalls loading.
			if (!r.optBoolean("presence", true)) continue;
			JSONArray ca = r.optJSONArray("connections");
			List<Connection> conns = new ArrayList<>();
			if (ca != null) {
				for (int j = 0; j < ca.length(); j++) {
					JSONObject c = ca.optJSONObject(j);
					if (c == null) continue;
					String uri = c.optString("uri", "");
					if (uri.isEmpty()) continue;
					conns.add(new Connection(stripSlash(uri), c.optBoolean("local"), c.optBoolean("relay")));
				}
			}
			String at = r.optString("accessToken", "");
			servers.add(new Server(r.optString("clientIdentifier"), r.optString("name", "Plex"),
					at.isEmpty() ? token : at, r.optBoolean("owned"), conns));
		}
		// Own servers first.
		servers.sort((s1, s2) -> Boolean.compare(s2.owned, s1.owned));
		return servers;
	}

	// ---- media server ----

	/**
	 * Probes all connections in parallel and returns the best reachable base URL, or null.
	 * Every probe is capped by the connect timeout, so a dead address costs at most ~5 s total.
	 */
	@Nullable
	static String pickConnection(String clientId, Server s) {
		List<Future<Boolean>> probes = new ArrayList<>(s.connections.size());
		for (Connection c : s.connections) {
			probes.add(probeExecutor.submit(() -> {
				try {
					request("GET", c.uri + "/identity", clientId, s.accessToken, CONNECT_TIMEOUT_MS, 8000);
					return true;
				} catch (Exception ex) {
					Log.d("Plex connection failed: ", c.uri, " ", ex);
					return false;
				}
			}));
		}

		String best = null;
		int bestRank = Integer.MAX_VALUE;
		long deadline = System.currentTimeMillis() + 10000;

		for (int i = 0; i < probes.size(); i++) {
			Connection c = s.connections.get(i);
			try {
				long wait = Math.max(1, deadline - System.currentTimeMillis());
				if (probes.get(i).get(wait, TimeUnit.MILLISECONDS) && (c.rank() < bestRank)) {
					best = c.uri;
					bestRank = c.rank();
				}
			} catch (Exception ignore) {
			}
		}

		return best;
	}

	static JSONObject container(String clientId, String base, String token, String path)
			throws IOException {
		String url = base + path;
		JSONObject o = json(request("GET", url, clientId, token, CONNECT_TIMEOUT_MS));
		JSONObject mc = o.optJSONObject("MediaContainer");
		if (mc == null) throw new IOException("Unexpected response: " + path);
		return mc;
	}

	static String withToken(String url, String token) {
		return url + (url.indexOf('?') == -1 ? '?' : '&') + "X-Plex-Token=" + Uri.encode(token);
	}

	@Nullable
	static String imageUrl(String base, String token, @Nullable String thumb, int size) {
		if ((thumb == null) || thumb.isEmpty()) return null;
		return base + "/photo/:/transcode?width=" + size + "&height=" + size + "&minSize=1&upscale=1&url="
				+ Uri.encode(thumb) + "&X-Plex-Token=" + Uri.encode(token);
	}

	// ---- HTTP ----

	private static String request(String method, String url, String clientId, @Nullable String token,
																int connectTimeout) throws IOException {
		return request(method, url, clientId, token, connectTimeout, READ_TIMEOUT_MS);
	}

	private static String request(String method, String url, String clientId, @Nullable String token,
																int connectTimeout, int readTimeout) throws IOException {
		HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
		try {
			c.setRequestMethod(method);
			c.setConnectTimeout(connectTimeout);
			c.setReadTimeout(readTimeout);
			c.setRequestProperty("Accept", "application/json");
			c.setRequestProperty("X-Plex-Client-Identifier", clientId);
			c.setRequestProperty("X-Plex-Product", PRODUCT);
			c.setRequestProperty("X-Plex-Version", "1.0");
			c.setRequestProperty("X-Plex-Platform", "Android");
			c.setRequestProperty("X-Plex-Device", Build.MODEL);
			c.setRequestProperty("X-Plex-Device-Name", PRODUCT + " (" + Build.MODEL + ")");
			if (token != null) c.setRequestProperty("X-Plex-Token", token);
			if ("POST".equals(method)) {
				c.setDoOutput(true);
				c.setFixedLengthStreamingMode(0);
			}

			int code = c.getResponseCode();
			if ((code < 200) || (code >= 300)) {
				throw new IOException("HTTP " + code + " for " + redact(url));
			}

			try (InputStream in = c.getInputStream()) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buf = new byte[8192];
				for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
				return out.toString(StandardCharsets.UTF_8.name());
			}
		} finally {
			c.disconnect();
		}
	}

	private static JSONObject json(String body) throws IOException {
		try {
			return new JSONObject(body);
		} catch (Exception ex) {
			throw new IOException("Invalid JSON response", ex);
		}
	}

	private static String stripSlash(String s) {
		return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
	}

	private static String redact(String url) {
		return url.replaceAll("X-Plex-Token=[^&]*", "X-Plex-Token=***");
	}
}
