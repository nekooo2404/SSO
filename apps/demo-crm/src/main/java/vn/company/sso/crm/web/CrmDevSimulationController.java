package vn.company.sso.crm.web;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.company.sso.crm.service.CrmOfflineSimulator;

@RestController
@Profile("dev")
@RequestMapping("/api/dev")
public class CrmDevSimulationController {

    private final CrmOfflineSimulator offlineSimulator;

    public CrmDevSimulationController(CrmOfflineSimulator offlineSimulator) {
        this.offlineSimulator = offlineSimulator;
    }

    @PostMapping("/simulate-offline")
    public ResponseEntity<CrmOfflineSimulator.SimulationState> simulateOffline(
            @RequestParam("offline") boolean offline
    ) {
        return ResponseEntity.ok(offlineSimulator.setOffline(offline));
    }
}
