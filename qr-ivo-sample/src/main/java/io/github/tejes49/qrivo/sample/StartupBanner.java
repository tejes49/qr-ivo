package io.github.tejes49.qrivo.sample;

import io.github.tejes49.qrivo.spring.QrIvoProperties;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Prints the URLs to open on a phone on the same Wi-Fi, and warns when the
 * placeholder UPI ID is still in use.
 */
@Component
class StartupBanner implements ApplicationListener<ApplicationReadyEvent> {

    static final String DEMO_VPA = "demo@upi";

    private static final Logger log = LoggerFactory.getLogger(StartupBanner.class);

    private final Environment env;
    private final QrIvoProperties properties;

    StartupBanner(Environment env, QrIvoProperties properties) {
        this.env = env;
        this.properties = properties;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        String port = env.getProperty("local.server.port", env.getProperty("server.port", "8080"));
        StringBuilder banner = new StringBuilder("\n\n  qr-ivo sample is running\n");
        banner.append("    On this computer:  http://localhost:").append(port).append('\n');
        List<String> lan = lanAddresses();
        if (lan.isEmpty()) {
            banner.append("    On your phone:     (no Wi-Fi/LAN address found)\n");
        }
        for (String ip : lan) {
            banner.append("    On your phone:     http://").append(ip).append(':').append(port).append('\n');
        }
        if (properties.getPayees().isEmpty()) {
            appendPayee(banner, "Payee:  ", properties.getPayeeName(), properties.getPayeeVpa());
        }
        properties.getPayees().forEach((id, payee) ->
                appendPayee(banner, "Payee " + id + ":", payee.getName(), payee.getVpa()));
        log.info(banner.toString());

        if (properties.getPayees().isEmpty() && DEMO_VPA.equals(properties.getPayeeVpa())) {
            log.warn("Using the placeholder UPI ID '{}'. Do NOT pay this QR code: it may belong to"
                    + " a stranger. Set QR_IVO_PAYEE_VPA and QR_IVO_PAYEE_NAME to your own.", DEMO_VPA);
        }
    }

    private static void appendPayee(StringBuilder banner, String label, String name, String vpa) {
        banner.append("    ").append(label).append("           ").append(name)
                .append(" <").append(vpa).append(">\n");
    }

    /** Site-local IPv4 addresses (192.168.x.x, 10.x.x.x, 172.16-31.x.x) of interfaces that are up. */
    static List<String> lanAddresses() {
        Set<String> physical = new LinkedHashSet<>();
        Set<String> all = new LinkedHashSet<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
                    continue;
                }
                boolean virtualAdapter = isVirtualAdapter(nic);
                for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        all.add(address.getHostAddress());
                        if (!virtualAdapter) {
                            physical.add(address.getHostAddress());
                        }
                    }
                }
            }
        } catch (SocketException e) {
            log.debug("Could not list network interfaces", e);
        }
        // If the name filter removed everything, show all rather than nothing.
        List<String> result = new ArrayList<>(physical.isEmpty() ? all : physical);
        // Home Wi-Fi is usually 192.168.x.x: show it first.
        result.sort((a, b) -> Boolean.compare(!a.startsWith("192.168."), !b.startsWith("192.168.")));
        return result;
    }

    /**
     * Hyper-V/WSL ("vEthernet"), Docker, VirtualBox, VMware and VPN adapters have
     * site-local addresses too, but a phone on the Wi-Fi can't reach them.
     */
    static boolean isVirtualAdapter(NetworkInterface nic) {
        String name = (nic.getName() + " " + nic.getDisplayName()).toLowerCase(java.util.Locale.ROOT);
        for (String marker : new String[] {"vethernet", "hyper-v", "wsl", "docker", "virtualbox",
                "vmware", "vmnet", "vbox", "tap", "tun", "wireguard", "tailscale", "zerotier", "utun",
                "br-", "veth"}) {
            if (name.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
