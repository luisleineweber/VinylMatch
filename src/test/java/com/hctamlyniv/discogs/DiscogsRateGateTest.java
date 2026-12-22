package com.hctamlyniv.discogs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DiscogsRateGateTest {

    @Test
    void failsFastInsteadOfHoldingTheCallerForAMinute() throws Exception {
        DiscogsRateGate gate = new DiscogsRateGate(2, 10);
        gate.acquire();
        gate.acquire();
        assertThrows(DiscogsTransientException.class, gate::acquire);
    }

    @Test
    void lookupsLeaveRoomForRequestsOfUsersAndOfEarlierRuns() throws Exception {
        DiscogsRateGate gate = new DiscogsRateGate(4, 10);
        gate.record();
        gate.observe(3);
        gate.observe(2);
        gate.acquire();
        assertThrows(DiscogsTransientException.class, gate::acquire);
    }
}
