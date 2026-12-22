package vn.company.sso.worker.probe;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

@FunctionalInterface
public interface DnsResolver {

    List<InetAddress> resolveAll(String fqdn) throws UnknownHostException;
}
