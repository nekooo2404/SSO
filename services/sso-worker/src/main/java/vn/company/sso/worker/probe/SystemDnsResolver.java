package vn.company.sso.worker.probe;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

@Component
public class SystemDnsResolver implements DnsResolver {

    @Override
    public List<InetAddress> resolveAll(String fqdn) throws UnknownHostException {
        return List.of(InetAddress.getAllByName(fqdn));
    }
}
