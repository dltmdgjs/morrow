package com.example.myserver.service;

import com.example.myserver.domain.member.Member;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

@Service
public class PasswordVerificationService {
    private static final Pattern BCRYPT = Pattern.compile(
            "^\\$2[ayb]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");
    private static final String SHA256_BCRYPT_PREFIX = "{bcrypt-sha256}";
    // Fixed test credential hash used only to equalize unknown-account verification cost.
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$10$WukpXp0oF8mmeEJm6nv8g./GZTJYMIXkIyGF8GEG2HiNolPzvwgUq";

    private final PasswordEncoder passwordEncoder;

    public PasswordVerificationService(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Verifies current BCrypt values and migrates a successfully verified legacy
     * plaintext value in-place. Hash-looking but malformed values never fall back to
     * plaintext comparison.
     */
    public boolean verifyAndUpgrade(Member member, String rawPassword) {
        if (member == null || rawPassword == null) return false;
        String stored = member.getPassword();
        if (stored == null || stored.isBlank()) return false;

        if (stored.startsWith(SHA256_BCRYPT_PREFIX)) {
            String bcrypt = stored.substring(SHA256_BCRYPT_PREFIX.length());
            if (!BCRYPT.matcher(bcrypt).matches()) {
                performDummyVerification(rawPassword);
                return false;
            }
            String prehashed = sha256Hex(rawPassword);
            if (!passwordEncoder.matches(prehashed, bcrypt)) return false;
            if (passwordEncoder.upgradeEncoding(bcrypt)) {
                member.changePasswordHash(
                        SHA256_BCRYPT_PREFIX + passwordEncoder.encode(prehashed));
            }
            return true;
        }

        if (BCRYPT.matcher(stored).matches()) {
            if (!PasswordPolicy.isDirectBcryptCompatible(rawPassword)) {
                performDummyVerification(rawPassword);
                return false;
            }
            if (!passwordEncoder.matches(rawPassword, stored)) return false;
            if (passwordEncoder.upgradeEncoding(stored)) {
                member.changePasswordHash(passwordEncoder.encode(rawPassword));
            }
            return true;
        }

        // A damaged or unsupported BCrypt-looking value must not be treated as plaintext.
        if (stored.startsWith("$2")) {
            performDummyVerification(rawPassword);
            return false;
        }
        if (!constantTimeEquals(stored, rawPassword)) {
            performDummyVerification(rawPassword);
            return false;
        }

        if (PasswordPolicy.isDirectBcryptCompatible(rawPassword)) {
            member.changePasswordHash(passwordEncoder.encode(rawPassword));
        } else {
            member.changePasswordHash(
                    SHA256_BCRYPT_PREFIX + passwordEncoder.encode(sha256Hex(rawPassword)));
        }
        return true;
    }

    public void performDummyVerification(String rawPassword) {
        String candidate = rawPassword == null ? "" : rawPassword;
        if (!PasswordPolicy.isDirectBcryptCompatible(candidate)) candidate = sha256Hex(candidate);
        passwordEncoder.matches(candidate, DUMMY_BCRYPT_HASH);
    }

    private static boolean constantTimeEquals(String first, String second) {
        return MessageDigest.isEqual(
                first.getBytes(StandardCharsets.UTF_8),
                second.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", impossible);
        }
    }
}
