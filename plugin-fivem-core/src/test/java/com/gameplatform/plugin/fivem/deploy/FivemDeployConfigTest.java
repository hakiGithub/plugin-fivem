package com.gameplatform.plugin.fivem.deploy;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.FivemExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 部署模板测试（契约 §8）。
 * <p>
 * 契约要求（票 FV-1 UT 清单）：部署模板含 {@code tty: true}。
 * 这不是风格问题：{@code spritsail/fivem} 镜像强制伪 TTY，缺了这一行容器<b>启动即崩</b>
 * （调研 01-fivem §1.1 / §6.1 R9）；同时它也是控制台 stdin 通道的前提。
 *
 * @author GamePlatform
 */
@DisplayName("FiveM docker-compose 部署模板")
class FivemDeployConfigTest {

    private final Map<String, Object> config = FivemDeployConfig.build();
    private final String template = String.valueOf(config.get("composeTemplate"));

    @Nested
    @DisplayName("契约硬要求")
    class ContractRequirements {

        @Test
        @DisplayName("模板必须含 tty: true —— 否则 spritsail/fivem 启动即崩")
        void templateHasTty() {
            assertThat(template).contains("tty: true");
            assertThat(template.lines().map(String::trim))
                    .contains("tty: true");
        }

        @Test
        @DisplayName("模板必须同时映射 30120 的 TCP 与 UDP，以及 40120 的 txAdmin 面板")
        void templateHasAllPorts() {
            assertThat(template).contains("30120/tcp");
            assertThat(template).contains("30120/udp");
            assertThat(template).contains("40120/tcp");
        }

        @Test
        @DisplayName("镜像为 spritsail/fivem，环境变量含 LICENSE_KEY / RCON_PASSWORD / ENABLE_TXADMIN")
        void templateHasImageAndEnv() {
            assertThat(template).contains("spritsail/fivem");
            assertThat(template).contains("LICENSE_KEY:");
            assertThat(template).contains("RCON_PASSWORD:");
            assertThat(template).contains("ENABLE_TXADMIN:");
        }

        @Test
        @DisplayName("数据卷挂在 /config（server-data）与 /txData")
        void templateHasVolumes() {
            assertThat(template).contains(":/config");
            assertThat(template).contains(":/txData");
        }

        @Test
        @DisplayName("工作目录必须是容器内 /config —— InstanceFileService 的根目录由此决定")
        void workingDirIsConfig() {
            assertThat(config).containsEntry("workingDir", "/config");
            assertThat(config).containsEntry("serviceName", "fivem");
            assertThat(config).containsEntry("imageRepo", "spritsail/fivem");
        }

        @Test
        @DisplayName("LICENSE_KEY 声明为必填变量（无 key 时 FXServer 直接退出）")
        void licenseKeyIsRequired() {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variables = (List<Map<String, Object>>) config.get("variables");

            assertThat(variables)
                    .filteredOn(v -> "LICENSE_KEY".equals(v.get("name")))
                    .hasSize(1)
                    .allSatisfy(v -> assertThat(v.get("required")).isEqualTo(true));

            assertThat(variables).extracting(v -> v.get("name"))
                    .contains("RCON_PASSWORD", "ENABLE_TXADMIN", "GAME_PORT", "TXADMIN_PORT");
        }

        @Test
        @DisplayName("变量名在模板中都有对应占位符（避免声明了变量但 compose 用不到）")
        void everyVariableHasPlaceholder() {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variables = (List<Map<String, Object>>) config.get("variables");

            assertThat(variables).isNotEmpty();
            for (Map<String, Object> variable : variables) {
                String name = String.valueOf(variable.get("name"));
                assertThat(template).as("模板占位符 ${%s}", name).contains("${" + name);
            }
        }

        @Test
        @DisplayName("命名卷声明与模板里的卷名一致")
        @SuppressWarnings("unchecked")
        void namedVolumesMatchTemplate() {
            List<String> namedVolumes = (List<String>) config.get("namedVolumes");

            assertThat(namedVolumes).contains("fivem-data", "fivem-txdata");
            assertThat(template).contains(":-fivem-data}");
            assertThat(template).contains(":-fivem-txdata}");
        }
    }

    @Nested
    @DisplayName("扩展点声明")
    class ExtensionDeclaration {

        @Test
        @DisplayName("getDeployConfigs() 返回 docker-compose 声明，模板含 tty: true")
        void declaresDockerCompose() {
            List<DeployConfigDeclaration> declarations = new FivemExtension().getDeployConfigs();

            assertThat(declarations).hasSize(1);
            DeployConfigDeclaration declaration = declarations.get(0);
            assertThat(declaration.deployType()).isEqualTo("docker-compose");
            assertThat(declaration.config()).isEqualTo(FivemDeployConfig.build());

            Object composeTemplate = declaration.config().get("composeTemplate");
            assertThat(composeTemplate).isInstanceOf(String.class);
            assertThat(String.valueOf(composeTemplate)).contains("tty: true");
        }

        @Test
        @DisplayName("默认端口常量与模板一致（30120 游戏 / 40120 txAdmin）")
        void defaultPortsMatchTemplate() {
            assertThat(FivemConstants.DEFAULT_GAME_PORT).isEqualTo(30120);
            assertThat(FivemConstants.DEFAULT_TXADMIN_PORT).isEqualTo(40120);
            assertThat(template).contains(":-30120}");
            assertThat(template).contains(":-40120}");
        }
    }
}
