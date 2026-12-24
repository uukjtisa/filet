package dev.niccc2007.filet.adb;

import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * The port this phone's own Wireless debugging listens on, found by asking the phone itself.
 *
 * Bug identified here: the port was only ever learned from what adbd announces over the Wi-Fi, and on
 * some phones an app in the background never hears that, while adbd is up and listening. The start then
 * ran out of looks and gave up. Android keeps the port in a property too, which Huawei leaves empty.
 *
 * So each port adbd can pick is tried for being taken, by taking it for an instant, and each taken one
 * is greeted over the phone's loopback the way adb greets. Only Wireless debugging answers that with a
 * request for TLS; any other program's port is left at that. Nothing leaves the phone. Connecting to
 * every port instead takes five times as long: 16 seconds on a phone of 2022.
 *
 * Java, so that it can be run on a phone by itself, without the app around it.
 */
public final class AdbPort {
    /** Where the system hands out ports by itself: adbd asks for "any". */
    static final int FIRST = 30_000;
    static final int LAST = 60_999;

    private static final int TAKERS = 4;
    private static final int GREETERS = 16;
    private static final int GREET_MS = 500;
    private static final int CNXN = 0x4e584e43;
    private static final int STLS = 0x534c5453;

    private AdbPort() {}

    /** The port, or 0 when none is found or [go] says no more. About a second of work; never on the main thread. */
    public static int find(BooleanSupplier go) {
        List<Integer> taken = taken(FIRST, LAST, go);
        if (Thread.currentThread().isInterrupted() || !go.getAsBoolean()) return 0;
        AtomicInteger next = new AtomicInteger();
        AtomicInteger found = new AtomicInteger();
        // Side by side: adb answers in a few milliseconds, all the others let the time run out.
        together(GREETERS, () -> {
            for (int i; found.get() == 0 && (i = next.getAndIncrement()) < taken.size() && go.getAsBoolean(); ) {
                if (isWireless(taken.get(i))) found.set(taken.get(i));
            }
        });
        return found.get();
    }

    /** The ports from [first] to [last] that are in use, by a listener or by a connection going out. */
    static List<Integer> taken(int first, int last, BooleanSupplier go) {
        List<Integer> found = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger next = new AtomicInteger(first);
        together(TAKERS, () -> {
            for (int port; (port = next.getAndIncrement()) <= last && go.getAsBoolean(); ) if (isTaken(port)) found.add(port);
        });
        return new ArrayList<>(found);
    }

    /** [work] on [n] threads, until all are done. Interrupted, it tells them too and doesn't wait. */
    private static void together(int n, Runnable work) {
        Thread[] all = new Thread[n];
        for (int i = 0; i < n; i++) {
            all[i] = new Thread(work, "adb-port");
            all[i].setDaemon(true);
            all[i].start();
        }
        try {
            for (Thread t : all) t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isTaken(int port) {
        try (ServerSocket s = new ServerSocket()) {
            s.setReuseAddress(false);
            s.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 1);
            return false;
        } catch (BindException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Whether what listens on [port] is adb over Wi-Fi. */
    static boolean isWireless(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), GREET_MS);
            s.setSoTimeout(GREET_MS);
            s.getOutputStream().write(greeting());
            byte[] head = new byte[24];
            InputStream in = s.getInputStream();
            for (int n = 0; n < head.length; ) {
                int r = in.read(head, n, head.length - n);
                if (r < 0) return false;
                n += r;
            }
            ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            return b.getInt(0) == STLS && b.getInt(20) == ~STLS;
        } catch (IOException e) {
            return false;
        }
    }

    /** adb's own first message: its version, the most it takes at once, and who it is. */
    static byte[] greeting() {
        byte[] who = {'h', 'o', 's', 't', ':', ':', 0};
        int sum = 0;
        for (byte x : who) sum += x & 0xFF;
        return ByteBuffer.allocate(24 + who.length).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CNXN).putInt(0x01000001).putInt(1 << 20).putInt(who.length).putInt(sum).putInt(~CNXN).put(who).array();
    }
}
