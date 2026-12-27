package com.ess.modules.auth.service;

import java.util.Optional;

/** Canonical binary representation of an HTTP transport peer; no name resolution or headers. */
final class LoginPeerAddress {
    private LoginPeerAddress() {}

    static Optional<byte[]> parse(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 45) return Optional.empty();
        if (!raw.contains(":")) {
            int[] ipv4 = parseIpv4(raw);
            if (ipv4 == null) return Optional.empty();
            byte[] mapped = new byte[16];
            mapped[10] = mapped[11] = (byte) 0xff;
            for (int i = 0; i < 4; i++) mapped[12 + i] = (byte) ipv4[i];
            return Optional.of(mapped);
        }
        String address = raw;
        if (raw.contains(".")) {
            int colon = raw.lastIndexOf(':');
            int[] tail = parseIpv4(raw.substring(colon + 1));
            if (tail == null) return Optional.empty();
            address = raw.substring(0, colon + 1)
                    + Integer.toHexString((tail[0] << 8) | tail[1]) + ":"
                    + Integer.toHexString((tail[2] << 8) | tail[3]);
        }
        int compression = address.indexOf("::");
        if (compression >= 0 && address.indexOf("::", compression + 2) >= 0) return Optional.empty();
        String[] left = groups(compression < 0 ? address : address.substring(0, compression));
        String[] right = groups(compression < 0 ? "" : address.substring(compression + 2));
        int nonzeroGroups = left.length + right.length;
        if (compression < 0 ? nonzeroGroups != 8 : nonzeroGroups >= 8) return Optional.empty();
        byte[] bytes = new byte[16];
        return putGroups(bytes, 0, left) && putGroups(bytes, 8 - right.length, right)
                ? Optional.of(bytes) : Optional.empty();
    }

    private static String[] groups(String side) {
        return side.isEmpty() ? new String[0] : side.split(":", -1);
    }

    private static boolean putGroups(byte[] target, int start, String[] groups) {
        for (int i = 0; i < groups.length; i++) {
            String group = groups[i];
            if (!group.matches("[0-9a-fA-F]{1,4}")) return false;
            int value = Integer.parseInt(group, 16);
            target[(start + i) * 2] = (byte) (value >>> 8);
            target[(start + i) * 2 + 1] = (byte) value;
        }
        return true;
    }

    private static int[] parseIpv4(String address) {
        String[] octets = address.split("\\.", -1);
        if (octets.length != 4) return null;
        int[] values = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!octets[i].matches("0|[1-9][0-9]{0,2}")) return null;
            values[i] = Integer.parseInt(octets[i]);
            if (values[i] > 255) return null;
        }
        return values;
    }
}
