package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.CrisisRecord;

/**
 * 来犯的场位占没占着（12-04：重生仇家排上以后路遇和鬼市全停）。排着、还没来人的那一场不占：路遇照出，
 * Threatening 会把它挪开、路遇了结再原样挪回，来人时刻和征兆都不动。占着的是：已经来了人，或者有路遇正借着场位。
 */
final class CrisisSlot {
    private CrisisSlot() { }

    static boolean occupied(CrisisRecord crisis) {
        return crisis.hasPending() && (crisis.getPending().getArrived() || crisis.getPending().getRoadRequest() > 0)
                || crisis.hasDeferred();
    }
}
