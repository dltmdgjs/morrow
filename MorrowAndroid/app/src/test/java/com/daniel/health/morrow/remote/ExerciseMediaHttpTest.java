package com.daniel.health.morrow.remote;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

/** Address bytes only: no public DNS, API, media or account is contacted. */
public final class ExerciseMediaHttpTest {
    @Test public void rejectsPrivateLocalSharedAndNonRoutableIpv4Addresses() throws Exception {
        for (int[] address : new int[][]{{0,0,0,0}, {10,0,0,1}, {127,0,0,1}, {169,254,1,2},
                {172,16,1,2}, {192,168,1,2}, {100,64,1,2}, {100,127,1,2}, {192,0,2,1},
                {198,18,1,2}, {198,19,1,2}, {198,51,100,1}, {203,0,113,1}, {224,0,0,1}, {255,255,255,255}}) {
            assertFalse(ExerciseMediaHttp.isPublicAddress(ipv4(address)));
        }
        assertTrue(ExerciseMediaHttp.isPublicAddress(ipv4(new int[]{8,8,8,8})));
    }

    @Test public void rejectsIpv6LoopbackLinkLocalAndUniqueLocalAddresses() throws Exception {
        byte[] loopback = new byte[16]; loopback[15] = 1;
        byte[] linkLocal = new byte[16]; linkLocal[0] = (byte) 0xfe; linkLocal[1] = (byte) 0x80;
        byte[] uniqueLocal = new byte[16]; uniqueLocal[0] = (byte) 0xfd;
        for (byte[] bytes : new byte[][]{new byte[16], loopback, linkLocal, uniqueLocal}) {
            assertFalse(ExerciseMediaHttp.isPublicAddress(InetAddress.getByAddress(bytes)));
        }
    }

    @Test public void mediaClientHasNoDiskCacheOrAppAuthInterceptorsAndCannotDowngradeRedirects() {
        assertNull(ExerciseMediaHttp.client().cache());
        assertTrue(ExerciseMediaHttp.client().interceptors().isEmpty());
        assertEquals(1, ExerciseMediaHttp.client().networkInterceptors().size());
        assertFalse(ExerciseMediaHttp.client().followSslRedirects());
        assertFalse(ExerciseMediaHttp.client().retryOnConnectionFailure());
    }

    private static InetAddress ipv4(int[] numbers) throws Exception {
        byte[] bytes = new byte[numbers.length];
        for (int i = 0; i < numbers.length; i++) bytes[i] = (byte) numbers[i];
        return InetAddress.getByAddress(bytes);
    }
}
