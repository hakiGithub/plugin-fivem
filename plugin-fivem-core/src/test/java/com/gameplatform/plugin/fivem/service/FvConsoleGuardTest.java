package com.gameplatform.plugin.fivem.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 控制台命令校验 / 审计脱敏 / 输出清洗测试。
 * <p>
 * 控制台通道等同 {@code system.console} 最高权限，命令里出现换行即可一次下发多条（提权），
 * 因此校验与脱敏是安全边界，不是格式美化。
 *
 * @author GamePlatform
 */
@DisplayName("控制台命令守卫")
class FvConsoleGuardTest {

    @Nested
    @DisplayName("校验")
    class Validation {

        @Test
        @DisplayName("普通命令通过校验并去首尾空白")
        void acceptsNormalCommands() {
            assertThat(FvConsoleGuard.validate("refresh")).isEqualTo("refresh");
            assertThat(FvConsoleGuard.validate("  start chat  ")).isEqualTo("start chat");
            assertThat(FvConsoleGuard.validate("ensure [cars]dlc_vehicles")).isEqualTo("ensure [cars]dlc_vehicles");
            assertThat(FvConsoleGuard.validate("set sv_hostname \"GPM\""))
                    .isEqualTo("set sv_hostname \"GPM\"");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("空命令被拒绝")
        void rejectsEmpty(String command) {
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate(command));
        }

        @Test
        @DisplayName("含换行的命令被拒绝（一次下发多条 = 提权）")
        void rejectsNewline() {
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("refresh\nquit"));
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("refresh\r\nquit"));
        }

        @Test
        @DisplayName("含其它控制字符（\\x00 / \\t / \\x1B）被拒绝")
        void rejectsControlChars() {
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("refresh\u0000"));
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("refresh\ttail"));
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("refresh\u001B[31m"));
        }

        @Test
        @DisplayName("超长命令被拒绝")
        void rejectsTooLong() {
            String longCommand = "set sv_hostname \"" + "a".repeat(1100) + "\"";
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate(longCommand));
        }

        @Test
        @DisplayName("命令名必须以字母开头（拒绝 shell 元字符打头）")
        void rejectsNonAlphabeticName() {
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("; rm -rf /"));
            assertThatThrownByIllegal(() -> FvConsoleGuard.validate("&& reboot"));
        }

        @Test
        @DisplayName("命令名提取取首词并转小写")
        void extractsCommandName() {
            assertThat(FvConsoleGuard.commandName("Refresh")).isEqualTo("refresh");
            assertThat(FvConsoleGuard.commandName("ensure chat")).isEqualTo("ensure");
            assertThat(FvConsoleGuard.commandName("")).isNull();
            assertThat(FvConsoleGuard.commandName(null)).isNull();
        }

        @Test
        @DisplayName("危险命令被标记（quit 关服 / rcon_password / add_principal 后门）")
        void flagsDangerousCommands() {
            assertThat(FvConsoleGuard.isDangerous("quit")).isTrue();
            assertThat(FvConsoleGuard.isDangerous("Quit \"bye\"")).isTrue();
            assertThat(FvConsoleGuard.isDangerous("rcon_password hack")).isTrue();
            assertThat(FvConsoleGuard.isDangerous("add_principal identifier.license:x group.admin")).isTrue();
            assertThat(FvConsoleGuard.isDangerous("refresh")).isFalse();
            assertThat(FvConsoleGuard.isDangerous("start chat")).isFalse();
        }
    }

    @Nested
    @DisplayName("审计脱敏")
    class AuditMasking {

        @Test
        @DisplayName("set 敏感项的值被打码（前后各 6 字符）")
        void masksSetSensitiveValue() {
            String masked = FvConsoleGuard.maskForAudit(
                    "set sv_licenseKey \"cfxk_AbCdEfGhIjKlMnOpQrStUvWxYz_123456\"");

            assertThat(masked).startsWith("set sv_licenseKey \"cfxk_A");
            assertThat(masked).endsWith("123456\"");
            assertThat(masked).doesNotContain("GhIjKlMn");
        }

        @Test
        @DisplayName("setr / sets 前缀的敏感项同样打码")
        void masksAllPrefixes() {
            String setr = FvConsoleGuard.maskForAudit("setr rcon_password \"SuperSecretRcon!\"");
            assertThat(setr).startsWith("setr rcon_password");
            assertThat(setr).doesNotContain("SuperSecretRcon!");

            String sets = FvConsoleGuard.maskForAudit("sets gpm_bridge_token 0123456789abcdef");
            assertThat(sets).startsWith("sets gpm_bridge_token");
            assertThat(sets).doesNotContain("0123456789abcdef");
        }

        @Test
        @DisplayName("rcon_password <值> 形式（无 set 前缀）也打码")
        void masksBareSensitiveCommand() {
            String masked = FvConsoleGuard.maskForAudit("rcon_password NewRconPass123456");

            assertThat(masked).startsWith("rcon_password NewRco");
            assertThat(masked).doesNotContain("NewRconPass123456");
        }

        @Test
        @DisplayName("普通命令与普通 convar 原样保留")
        void keepsPlainCommands() {
            assertThat(FvConsoleGuard.maskForAudit("refresh")).isEqualTo("refresh");
            assertThat(FvConsoleGuard.maskForAudit("set sv_hostname \"GPM\""))
                    .isEqualTo("set sv_hostname \"GPM\"");
            assertThat(FvConsoleGuard.maskForAudit("ensure chat")).isEqualTo("ensure chat");
        }

        @Test
        @DisplayName("输出里的已知敏感值被整段替换")
        void scrubsOutputSecrets() {
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("sv_licenseKey", "cfxk_AbCdEfGhIjKlMnOpQrStUvWxYz_123456");

            String scrubbed = FvConsoleGuard.scrubSecrets(
                    "Loaded license cfxk_AbCdEfGhIjKlMnOpQrStUvWxYz_123456 for server", secrets);

            assertThat(scrubbed).doesNotContain("GhIjKlMn");
            assertThat(scrubbed).contains("Loaded license");
        }

        @Test
        @DisplayName("过短的敏感值不参与替换（避免误伤普通文本）")
        void ignoresShortSecrets() {
            assertThat(FvConsoleGuard.scrubSecrets("abc is here", Map.of("k", "abc")))
                    .isEqualTo("abc is here");
        }
    }

    @Nested
    @DisplayName("输出清洗")
    class OutputCleaning {

        @Test
        @DisplayName("剔除 ANSI 颜色序列（TTY 下 FXServer 会带颜色码）")
        void stripsAnsi() {
            assertThat(FvConsoleGuard.cleanOutput("\u001B[31mred\u001B[0m text")).isEqualTo("red text");
            assertThat(FvConsoleGuard.cleanOutput("\u001B[?25lhidden")).isEqualTo("hidden");
        }

        @Test
        @DisplayName("统一换行符")
        void normalizesNewlines() {
            assertThat(FvConsoleGuard.cleanOutput("a\r\nb\rc")).isEqualTo("a\nb\nc");
        }

        @Test
        @DisplayName("拆行时去掉尾部空行")
        void splitsLines() {
            assertThat(FvConsoleGuard.toLines("a\nb\n\n")).containsExactly("a", "b");
            assertThat(FvConsoleGuard.toLines(null)).isEmpty();
        }
    }

    private static void assertThatThrownByIllegal(Runnable r) {
        try {
            r.run();
            throw new AssertionError("预期抛出 IllegalArgumentException，但正常返回了");
        } catch (IllegalArgumentException expected) {
            assertThat(expected.getMessage()).isNotBlank();
        }
    }
}
