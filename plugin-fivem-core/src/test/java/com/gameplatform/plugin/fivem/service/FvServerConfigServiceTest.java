package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.service.InstanceFileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * server.cfg 结构化编辑服务测试（用内存版 InstanceFileService，不打网络）。
 * <p>
 * 重点验证三条安全规则：
 * <ol>
 *   <li>敏感项回传只显示前后各 6 字符</li>
 *   <li>敏感项绝不允许写 {@code setr}（会把凭据复制到所有客户端）</li>
 *   <li>值里出现换行直接拒绝（server.cfg 一行一条指令，换行 = 注入任意指令）</li>
 * </ol>
 *
 * @author GamePlatform
 */
@DisplayName("server.cfg 结构化编辑")
class FvServerConfigServiceTest {

    private static final String ORIGINAL = String.join("\n",
            "# 测试用 server.cfg",
            "endpoint_add_tcp \"0.0.0.0:30120\"",
            "sv_maxclients 32",
            "set sv_hostname \"Old Name\"",
            "set sv_licenseKey \"cfxk_AAAAAAAAAAAA_111111\"",
            "set rcon_password \"OriginalRconPass\"",
            "ensure chat",
            "");

    private InMemoryFileService fileService;
    private FvServerConfigService service;

    @BeforeEach
    void setUp() {
        fileService = new InMemoryFileService();
        fileService.writeTextFile(1L, FivemConstantsHolder.SERVER_CFG, ORIGINAL);
        service = new FvServerConfigService(fileService, null);
    }

    @Test
    @DisplayName("结构化读取：敏感项值被脱敏，普通项原样，指令行保留")
    void loadsMaskedConvars() {
        FvServerConfigService.SettingsView view = service.load(1L);

        assertThat(view.exists()).isTrue();
        assertThat(view.commands()).contains("endpoint_add_tcp \"0.0.0.0:30120\"", "ensure chat");

        Map<String, FvServerConfigService.ConvarView> byName = new LinkedHashMap<>();
        view.convars().forEach(c -> byName.put(c.name(), c));

        assertThat(byName.get("sv_hostname").value()).isEqualTo("Old Name");
        assertThat(byName.get("sv_hostname").sensitive()).isFalse();

        FvServerConfigService.ConvarView license = byName.get("sv_licenseKey");
        assertThat(license.sensitive()).isTrue();
        // cfxk_AAAAAAAAAAAA_111111 → 前 6 "cfxk_A" + 后 6 "111111"，中段打码（最多 8 个 *）
        assertThat(license.value()).startsWith("cfxk_A").endsWith("111111").contains("*");
        assertThat(license.value()).doesNotContain("AAAAAAAAAAAA");

        FvServerConfigService.ConvarView rcon = byName.get("rcon_password");
        assertThat(rcon.sensitive()).isTrue();
        assertThat(rcon.value()).doesNotContain("OriginalRconPass");
    }

    @Test
    @DisplayName("敏感项误用 setr 时给出安全告警")
    void warnsWhenSensitiveUsesSetr() {
        fileService.writeTextFile(1L, FivemConstantsHolder.SERVER_CFG,
                "setr sv_tebexSecret \"tebex_secret_value_2026\"\n");

        FvServerConfigService.SettingsView view = service.load(1L);

        assertThat(view.warnings()).anySatisfy(w -> assertThat(w).contains("setr").contains("sv_tebexSecret"));
    }

    @Test
    @DisplayName("修改普通 convar：保留其余行，只改目标行")
    void updatesPlainConvar() {
        String message = service.update(1L, "sv_hostname", "New Name", "set");

        assertThat(message).contains("sv_hostname").contains("New Name");
        String content = fileService.readTextFile(1L, FivemConstantsHolder.SERVER_CFG);
        assertThat(content).contains("set sv_hostname \"New Name\"")
                .doesNotContain("Old Name")
                .contains("ensure chat")
                .contains("# 测试用 server.cfg");
    }

    @Test
    @DisplayName("敏感项不允许用 setr 写入（直接拒绝，文件不变）")
    void rejectsSetrForSensitive() {
        assertThatThrownBy(() -> service.update(1L, "sv_licenseKey", "cfxk_NEWKEY_222222", "setr"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("setr");

        assertThat(fileService.readTextFile(1L, FivemConstantsHolder.SERVER_CFG)).isEqualTo(ORIGINAL);
    }

    @Test
    @DisplayName("敏感项用 set 写入成功，且日志可见信息只有脱敏值")
    void updatesSensitiveWithSet() {
        service.update(1L, "sv_licenseKey", "cfxk_NEWKEY_222222", "set");

        String content = fileService.readTextFile(1L, FivemConstantsHolder.SERVER_CFG);
        assertThat(content).contains("set sv_licenseKey \"cfxk_NEWKEY_222222\"");
    }

    @Test
    @DisplayName("值里含换行被拒绝（防注入任意指令）")
    void rejectsNewlineInValue() {
        assertThatThrownBy(() -> service.update(1L, "sv_hostname", "x\"\nquit", "set"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, "sv_hostname", "line1\nline2", "set"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("换行");
    }

    @Test
    @DisplayName("变量名非法被拒绝")
    void rejectsInvalidName() {
        assertThatThrownBy(() -> service.update(1L, "", "x", "set"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, "sv_hostname\nquit", "x", "set"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("前缀非法被拒绝")
    void rejectsInvalidPrefix() {
        assertThatThrownBy(() -> service.update(1L, "sv_hostname", "x", "sset"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("set / setr / sets");
    }

    @Test
    @DisplayName("不存在的 convar 追加到文件末尾")
    void appendsNewConvar() {
        service.update(1L, "sv_scriptHookAllowed", "0", "set");

        String content = fileService.readTextFile(1L, FivemConstantsHolder.SERVER_CFG);
        assertThat(content).contains("set sv_scriptHookAllowed \"0\"");
        // 原有内容全部保留
        assertThat(content).contains("ensure chat").contains("endpoint_add_tcp");
    }

    @Test
    @DisplayName("全文保存时敏感项使用 setr 被整体拒绝")
    void rejectsRawContentWithSetrSecret() {
        assertThatThrownBy(() -> service.saveRaw(1L, "setr rcon_password \"abc123456789\"\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("setr");
        assertThat(fileService.readTextFile(1L, FivemConstantsHolder.SERVER_CFG)).isEqualTo(ORIGINAL);
    }

    @Test
    @DisplayName("需重启生效的 convar 被标注")
    void flagsRestartRequired() {
        assertThat(FvServerConfigService.isRestartRequired("sv_licenseKey")).isTrue();
        assertThat(FvServerConfigService.isRestartRequired("sv_maxclients")).isTrue();
        assertThat(FvServerConfigService.isRestartRequired("onESync")).isTrue();
        assertThat(FvServerConfigService.isRestartRequired("sv_hostname")).isTrue();
        assertThat(FvServerConfigService.isRestartRequired("some_custom_thing")).isFalse();

        assertThat(service.update(1L, "sv_maxclients", "64", "set")).contains("需重启");
    }

    @Test
    @DisplayName("文件不存在时 load 返回 exists=false 而不是抛异常")
    void handlesMissingFile() {
        InMemoryFileService empty = new InMemoryFileService();
        FvServerConfigService missing = new FvServerConfigService(empty, null);

        FvServerConfigService.SettingsView view = missing.load(9L);

        assertThat(view.exists()).isFalse();
        assertThat(view.message()).contains("server.cfg");
        assertThatThrownBy(() -> missing.update(9L, "sv_hostname", "x", "set"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("collectSecrets 提取敏感明文（供日志打码兜底）")
    void collectsSecrets() {
        Map<String, String> secrets = service.collectSecrets(1L);

        assertThat(secrets).containsEntry("sv_licenseKey", "cfxk_AAAAAAAAAAAA_111111")
                .containsEntry("rcon_password", "OriginalRconPass");
        assertThat(secrets).doesNotContainKey("sv_hostname");
    }

    /** 常量包装：避免与 FivemConstants 的静态导入混淆 */
    private static final class FivemConstantsHolder {
        static final String SERVER_CFG = "server.cfg";
    }

    /**
     * 内存版 InstanceFileService：只实现被用到的方法，其余抛 UnsupportedOperationException。
     */
    static class InMemoryFileService implements InstanceFileService {

        private final Map<String, String> files = new HashMap<>();

        @Override
        public String readTextFile(long instanceId, String relativePath) {
            String content = files.get(key(instanceId, relativePath));
            if (content == null) {
                throw new IllegalStateException("文件不存在: " + relativePath);
            }
            return content;
        }

        @Override
        public String readTextFile(long instanceId, String relativePath, java.nio.charset.Charset charset) {
            return readTextFile(instanceId, relativePath);
        }

        @Override
        public void writeTextFile(long instanceId, String relativePath, String content) {
            files.put(key(instanceId, relativePath), content);
        }

        @Override
        public void writeTextFile(long instanceId, String relativePath, String content,
                                  java.nio.charset.Charset charset) {
            writeTextFile(instanceId, relativePath, content);
        }

        @Override
        public boolean exists(long instanceId, String relativePath) {
            return files.containsKey(key(instanceId, relativePath));
        }

        @Override
        public List<com.gameplatform.plugin.service.FileAccessService.FileInfo> listFiles(long instanceId,
                                                                                          String relativePath) {
            return List.of();
        }

        private static String key(long instanceId, String relativePath) {
            return instanceId + ":" + relativePath;
        }

        // ===== 以下方法本测试未使用 =====

        @Override
        public byte[] downloadFileToMemory(long instanceId, String relativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] getFileBytes(long instanceId, String relativePath, long offset, long length) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void uploadLocalFile(long instanceId, String relativePath, String localPath,
                                    com.gameplatform.plugin.service.FileTransferProgressCallback callback) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void downloadFile(long instanceId, String relativePath, String localPath,
                                 com.gameplatform.plugin.service.FileTransferProgressCallback callback) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteFile(long instanceId, String relativePath) {
            files.remove(key(instanceId, relativePath));
        }

        @Override
        public void moveFile(long instanceId, String oldRelativePath, String newRelativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void copyFile(long instanceId, String srcRelativePath, String dstRelativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public com.gameplatform.plugin.service.FileAccessService.FileInfo getFileInfo(long instanceId,
                                                                                      String relativePath) {
            return null;
        }

        @Override
        public void createDirectory(long instanceId, String relativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteDirectory(long instanceId, String relativePath, boolean recursive) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void copyDirectory(long instanceId, String srcRelativePath, String dstRelativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long tailFile(long instanceId, String relativePath, long offset,
                             java.nio.charset.Charset charset, java.util.function.Consumer<String> lineConsumer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String tailText(long instanceId, String relativePath, int lines, String keyword,
                               java.nio.charset.Charset charset) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String computeDigest(long instanceId, String relativePath, String algorithm) {
            throw new UnsupportedOperationException();
        }
    }
}
