package com.github.nghiatm.robotframeworkplugin.psi.util;

import java.net.ServerSocket;

public class NetUtil {
    public static int findFreePort(int startPort, Integer endPort) {
        try {
            try (ServerSocket socket = new ServerSocket(startPort)) {
                return startPort;
            }
        } catch (Exception ignored) {
        }

        if (endPort == null) {
            try (ServerSocket socket = new ServerSocket(0)) {
                return socket.getLocalPort();
            } catch (Exception e) {
                throw new RuntimeException("Unable to find a free port", e);
            }
        } else {
            for (int port = startPort; port <= endPort; port++) {
                try (ServerSocket socket = new ServerSocket(port)) {
                    return port;
                } catch (Exception ignored) {
                }
            }
            try (ServerSocket socket = new ServerSocket(0)) {
                return socket.getLocalPort();
            } catch (Exception e) {
                throw new RuntimeException("Unable to find a free port", e);
            }
        }
    }
}
