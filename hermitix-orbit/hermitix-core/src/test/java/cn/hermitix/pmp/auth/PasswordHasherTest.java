package cn.hermitix.pmp.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * PasswordHasher 正反案例。
 *
 * <p>反例直戳安全性质（禁可逆、禁恒定输出、禁解析错当匹配），不是为覆盖率凑数。
 */
class PasswordHasherTest {
    private final PasswordHasher hasher = new PasswordHasher(1000);

    @Test
    @DisplayName("正例：同一明文 verify 通过")
    void verifiesCorrectPassword() {
        String stored = hasher.hash("correct horse battery staple");
        assertTrue(hasher.verify("correct horse battery staple", stored));
    }

    @Test
    @DisplayName("反例：错误明文 verify 拒绝")
    void rejectsWrongPassword() {
        String stored = hasher.hash("real password");
        assertFalse(hasher.verify("wrong password", stored));
    }

    @Test
    @DisplayName("反例：同一明文两次哈希输出不同（随机盐）")
    void samePasswordHashesDifferently() {
        assertNotEquals(hasher.hash("same"), hasher.hash("same"));
    }

    @Test
    @DisplayName("反例：A 用户的存储串不能验证 B 账户口令（盐绑定）")
    void crossUserHashDoesNotVerify() {
        String aliceStored = hasher.hash("shared secret");
        // 窃取他人存储串持同一口令必须失败——哈希与盐绑定，换个 stored 就是另一账户
        String bobStored = hasher.hash("another password");
        assertFalse(hasher.verify("shared secret", bobStored));
        assertTrue(hasher.verify("shared secret", aliceStored));
    }

    @Test
    @DisplayName("反例：篡改存储串任一段即拒（fail-closed，禁解析错放行）")
    void rejectsTamperedStoredValue() {
        String stored = hasher.hash("password-123");
        String[] parts = stored.split("\\$", -1);
        String tampered = parts[0] + "$" + parts[1] + "$" + parts[2] + "$" + parts[3].substring(1);
        assertFalse(hasher.verify("password-123", tampered));
    }

    @Test
    @DisplayName("反例：非本算法前缀/残缺串一律拒（禁把格式错当匹配）")
    void rejectsForeignFormats() {
        assertFalse(hasher.verify("anything", "md5$1$c2FsdA$aGFzaA"));
        assertFalse(hasher.verify("anything", "pbkdf2-sha256$210000$onlysalt"));
        assertFalse(hasher.verify("anything", ""));
    }

    @Test
    @DisplayName("反例：null 输入不抛 NPE，一律 false")
    void nullInputsAreRejected() {
        String stored = hasher.hash("p");
        assertFalse(hasher.verify(null, stored));
        assertFalse(hasher.verify("p", null));
    }
}
