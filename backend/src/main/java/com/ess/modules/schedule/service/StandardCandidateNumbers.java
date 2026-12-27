package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.text.DecimalFormatSymbols;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Formats candidate numbers and allocates free values before the service writes any seating data. */
final class StandardCandidateNumbers {
    private StandardCandidateNumbers() {}

    static final int MAX_SBD_SEQUENCE = 999;
    static final int MAX_SBD_LENGTH = 50;
    private static final int ROOM_HASH_SUFFIX_LENGTH = 8;

    static String normalizeTermCode(String academicTerm) {
        if (academicTerm == null || academicTerm.isBlank()) {
            return "";
        }
        String trimmed = academicTerm.trim();
        java.util.regex.Matcher hkMatcher = java.util.regex.Pattern
                .compile("(?i)^HK\\s*(\\d)[\\s\\-_]*20(\\d{2})(?:[\\s\\-_]*20\\d{2})?$")
                .matcher(trimmed);
        if (hkMatcher.matches()) {
            return "HK" + hkMatcher.group(1) + hkMatcher.group(2);
        }
        java.util.regex.Matcher dotMatcher = java.util.regex.Pattern
                .compile("^20(\\d{2})\\.(\\d)$")
                .matcher(trimmed);
        if (dotMatcher.matches()) {
            return "HK" + dotMatcher.group(2) + dotMatcher.group(1);
        }
        String clean = trimmed.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return clean.length() > 14 ? clean.substring(0, 14) : clean;
    }

    static String format(String academicTerm, String roomCode, int sequenceNumber) {
        String cleanRoom = cleanRoomCode(roomCode);
        validateSbdSequenceRange(sequenceNumber, cleanRoom);
        String termCode = normalizeTermCode(academicTerm);
        if (termCode.isEmpty()) {
            String boundedRoom = fitRoomCodeToBudget(cleanRoom, MAX_SBD_LENGTH - 4);
            return String.format("%s-%03d", boundedRoom, sequenceNumber);
        }
        int maxRoomLen = MAX_SBD_LENGTH - termCode.length() - 5;
        String boundedRoom = fitRoomCodeToBudget(cleanRoom, maxRoomLen);
        return String.format("%s_%s_%03d", termCode, boundedRoom, sequenceNumber);
    }

    private static String fitRoomCodeToBudget(String cleanRoom, int maxRoomLen) {
        if (cleanRoom.length() <= maxRoomLen) {
            return cleanRoom;
        }
        String hash = sha256HexUpper(cleanRoom, ROOM_HASH_SUFFIX_LENGTH);
        if (maxRoomLen <= ROOM_HASH_SUFFIX_LENGTH) {
            return hash.substring(0, Math.max(1, maxRoomLen));
        }
        int prefixLen = maxRoomLen - ROOM_HASH_SUFFIX_LENGTH;
        return cleanRoom.substring(0, prefixLen) + hash;
    }

    private static String sha256HexUpper(String input, int hexLength) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hexLength);
            for (byte b : digest) {
                if (sb.length() >= hexLength) {
                    break;
                }
                sb.append(String.format("%02X", b));
            }
            return sb.length() > hexLength ? sb.substring(0, hexLength) : sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static void validateSbdSequenceRange(int sequenceNumber, String scopeLabel) {
        if (sequenceNumber < 1 || sequenceNumber > MAX_SBD_SEQUENCE) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Số thứ tự SBD cho " + scopeLabel + " (" + sequenceNumber
                            + ") vượt quá phạm vi chuẩn 001..999. Vui lòng phân bổ thêm phòng thi hoặc tách đợt thi.");
        }
    }

    private static String cleanRoomCode(String roomCode) {
        if (roomCode == null || roomCode.isBlank()) {
            return "P00";
        }
        String clean = roomCode.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return clean.isEmpty() ? "P00" : clean;
    }

    static String prefix(String academicTerm, String roomCode) {
        String cleanRoom = cleanRoomCode(roomCode);
        String termCode = normalizeTermCode(academicTerm);
        if (termCode.isEmpty()) {
            return fitRoomCodeToBudget(cleanRoom, MAX_SBD_LENGTH - 4);
        }
        int maxRoomLen = MAX_SBD_LENGTH - termCode.length() - 5;
        return termCode + "_" + fitRoomCodeToBudget(cleanRoom, maxRoomLen);
    }

    static List<String> allocate(String academicTerm, String roomCode, int count, Set<String> previouslyClaimed) {
        var claimed = new HashSet<>(previouslyClaimed);
        var result = new ArrayList<String>(count);
        if (count == 0) return result;
        String cleanRoom = cleanRoomCode(roomCode);
        String termCode = normalizeTermCode(academicTerm);
        String prefixWithSeparator = termCode.isEmpty()
                ? fitRoomCodeToBudget(cleanRoom, MAX_SBD_LENGTH - 4) + "-"
                : termCode + "_" + fitRoomCodeToBudget(cleanRoom, MAX_SBD_LENGTH - termCode.length() - 5) + "_";
        char zeroDigit = DecimalFormatSymbols.getInstance(Locale.getDefault(Locale.Category.FORMAT)).getZeroDigit();
        int sequence = 1;
        for (int i = 0; i < count; i++) {
            String number;
            do {
                validateSbdSequenceRange(sequence, cleanRoom);
                // Match Formatter's default FORMAT locale digits without a Formatter per student.
                int n = sequence++;
                number = prefixWithSeparator + (char) (zeroDigit + n / 100)
                        + (char) (zeroDigit + n / 10 % 10) + (char) (zeroDigit + n % 10);
            } while (!claimed.add(number.toUpperCase(Locale.ROOT)));
            result.add(number);
        }
        return result;
    }
}
