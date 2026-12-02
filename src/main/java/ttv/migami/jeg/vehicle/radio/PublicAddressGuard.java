package ttv.migami.jeg.vehicle.radio;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import javax.annotation.Nullable;
import org.apache.http.HttpHost;
import org.apache.http.conn.socket.PlainConnectionSocketFactory;
import org.apache.http.conn.ssl.DefaultHostnameVerifier;
import org.apache.http.conn.ssl.SSLConnectionSocketFactory;
import org.apache.http.protocol.HttpContext;
import org.apache.http.ssl.SSLContexts;

/**
 * Keeps player-supplied radio links on the public internet: a link (or a redirect it leads to) that points at the
 * server itself, its LAN, or a cloud metadata address is refused, so a radio cannot be used to make the server call
 * into its own network. The check runs on the address each connection actually dials, so DNS tricks and redirects
 * are covered too.
 */
public final class PublicAddressGuard {
    public static final String BLOCKED_MESSAGE = "Blocked: radio links must point to a public internet address";

    private PublicAddressGuard() {}

    /** Whether {@code address} is an ordinary public internet address. */
    public static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (b.length == 4) {
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            int b2 = b[2] & 0xFF;
            if (b0 == 0) return false;                                  // 0.0.0.0/8
            if (b0 == 100 && (b1 & 0xC0) == 64) return false;          // 100.64.0.0/10 carrier-grade NAT
            if (b0 == 192 && b1 == 0 && b2 == 0) return false;         // 192.0.0.0/24 protocol assignments
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false;     // 198.18.0.0/15 benchmarking
            return b0 < 240;                                            // 240.0.0.0/4 reserved + broadcast
        }
        if (b.length == 16) {
            if ((b[0] & 0xFE) == 0xFC) return false;                   // fc00::/7 unique local
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {  // ::ffff:a.b.c.d
                try {
                    return isPublic(InetAddress.getByAddress(Arrays.copyOfRange(b, 12, 16)));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Resolves an http(s) link's host and returns why it is refused, or null when every address it resolves to is
     * public. Non-http(s) links return a refusal too.
     */
    @Nullable
    public static String refusalFor(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            return "Not a valid link";
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return "Only http and https links are supported";
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return "Not a valid link";
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (!isPublic(address)) {
                    return BLOCKED_MESSAGE;
                }
            }
        } catch (UnknownHostException e) {
            return "Unknown host: " + host;
        }
        return null;
    }

    private static void check(@Nullable InetSocketAddress remote) throws IOException {
        InetAddress address = remote == null ? null : remote.getAddress();
        if (address == null || !isPublic(address)) {
            throw new ConnectException(BLOCKED_MESSAGE);
        }
    }

    /** Plain-http socket factory that refuses non-public addresses. */
    public static PlainConnectionSocketFactory plainFactory() {
        return new PlainConnectionSocketFactory() {
            @Override
            public Socket connectSocket(int connectTimeout, Socket socket, HttpHost host, InetSocketAddress remoteAddress,
                                        InetSocketAddress localAddress, HttpContext context) throws IOException {
                check(remoteAddress);
                return super.connectSocket(connectTimeout, socket, host, remoteAddress, localAddress, context);
            }
        };
    }

    /** TLS socket factory (system trust, standard hostname checks) that refuses non-public addresses. */
    public static SSLConnectionSocketFactory sslFactory() {
        return new SSLConnectionSocketFactory(SSLContexts.createDefault(), new DefaultHostnameVerifier()) {
            @Override
            public Socket connectSocket(int connectTimeout, Socket socket, HttpHost host, InetSocketAddress remoteAddress,
                                        InetSocketAddress localAddress, HttpContext context) throws IOException {
                check(remoteAddress);
                return super.connectSocket(connectTimeout, socket, host, remoteAddress, localAddress, context);
            }
        };
    }
}
