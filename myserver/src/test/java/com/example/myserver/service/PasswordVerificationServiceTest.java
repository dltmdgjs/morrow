package com.example.myserver.service;

import com.example.myserver.domain.member.Member;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordVerificationServiceTest {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final PasswordVerificationService passwords =
            new PasswordVerificationService(encoder);

    @Test
    void verifiesBcryptWithoutPersistingPlaintext() {
        Member member = new Member("bcrypt@example.com", encoder.encode("correct-password"), "회원");

        assertThat(passwords.verifyAndUpgrade(member, "correct-password")).isTrue();
        assertThat(member.getPassword()).startsWith("$2");
        assertThat(member.getPassword()).doesNotContain("correct-password");
    }

    @Test
    void successfulLegacyLoginMigratesPlaintextToBcrypt() {
        Member member = new Member("legacy@example.com", "legacy-password", "회원");

        assertThat(passwords.verifyAndUpgrade(member, "legacy-password")).isTrue();
        assertThat(member.getPassword()).startsWith("$2");
        assertThat(encoder.matches("legacy-password", member.getPassword())).isTrue();
    }

    @Test
    void wrongLegacyPasswordAndMalformedBcryptNeverMigrate() {
        Member legacy = new Member("wrong@example.com", "legacy-password", "회원");
        Member malformed = new Member("broken@example.com", "$2-not-a-valid-hash", "회원");

        assertThat(passwords.verifyAndUpgrade(legacy, "wrong-password")).isFalse();
        assertThat(legacy.getPassword()).isEqualTo("legacy-password");
        assertThat(passwords.verifyAndUpgrade(malformed, "$2-not-a-valid-hash")).isFalse();
        assertThat(malformed.getPassword()).isEqualTo("$2-not-a-valid-hash");
    }

    @Test
    void oversizedLegacyUtf8PasswordMigratesThroughVersionedSha256Bcrypt() {
        String longUtf8Password = "긴비밀번호".repeat(20);
        Member member = new Member("long-legacy@example.com", longUtf8Password, "회원");

        assertThat(passwords.verifyAndUpgrade(member, longUtf8Password)).isTrue();
        assertThat(member.getPassword()).startsWith("{bcrypt-sha256}$2");
        assertThat(member.getPassword()).doesNotContain(longUtf8Password);
        assertThat(passwords.verifyAndUpgrade(member, longUtf8Password)).isTrue();
        assertThat(passwords.verifyAndUpgrade(member, longUtf8Password + "x")).isFalse();
    }
}
