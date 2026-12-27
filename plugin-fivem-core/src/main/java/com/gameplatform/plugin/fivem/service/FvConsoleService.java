package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.service.FileAccessService;
import com.gameplatform.plugin.fivem.FivemConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FXServer 控制台服务：经 docker 主进程 stdin 下发命令（一期唯一命令通道）。
 * <p>
 * <b>通道依据</b>（调研 01-fivem §2.3.5）：txAdmin 自己就是靠 {@code proc.stdin.write(command + '\n')}
 * 驱动 FXServer 的；FXServer 的控制台就是标准输入输出，stdin 是一等公民的命令入口，不是 hack。
 * <p>
 * <b>为什么不写宿主 RconService</b>（调研 §2.1）：FXServer 的 RCON 是 UDP + Quake3 风格
 * （{@code FF FF FF FF} + {@code rcon} + 空格 + {@code 密码 命令}），与 Source RCON（TCP + 4 字节包头）
 * 在传输层和报文格式上都不兼容；且它无账号、无权限范围、无审计，密码明文走公网 UDP。
 * <p>
 * <b>为什么不走 txAdmin API</b>（调研 §2.3）：txAdmin 没有稳定 REST API，只有 session cookie + CSRF，
 * 唯一 token 化端点 {@code /host/status} 只读。依赖它等于随时被版本升级打破。
 * <p>
 * <b>实现选择</b>：{@code docker exec -i <cid> sh -lc 'cat > /proc/1/fd/0'} 把命令写进容器
 * <b>主进程（PID 1 = FXServer / txAdmin monitor）</b>的 stdin。直接 {@code docker attach} 会与用户
 * 的交互终端抢占输入，且 attach 断开会引发容器信号问题；exec 写主进程 fd 是单向、无副作用的方式。
 * 命令以 base64 传输，杜绝任何 shell 元字符参与拼接。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvConsoleService {

    /** 写主进程 stdin 的远程命令模板；%s 为 base64 编码后的命令（含结尾换行） */
    private static final String STDIN_SCRIPT =
            "printf %s | base64 -d > /proc/1/fd/0";

    /** exec 超时：写 stdin 是毫秒级操作，10s 足够 */
    private static final long EXEC_TIMEOUT_MS = 10_000L;

    private final FvInstanceContext instanceContext;
    private final FileAccessService fileAccessService;

    /** 每实例命令历史（最新在后） */
    private final Map<Long, Deque<ConsoleEntry>> histories = new ConcurrentHashMap<>();

    /**
     * 执行控制台命令。
     * <p>
     * 命令会先经 {@link FvConsoleGuard#validate(String)} 校验（拒换行/控制字符），
     * 历史与日志里记录 {@link FvConsoleGuard#maskForAudit(String)} 脱敏后的形式。
     *
     * @param instanceId 实例 ID
     * @param command    控制台命令（如 {@code refresh}、{@code start chat}）
     * @return 执行结果
     * @throws IllegalArgumentException 命令非法（空/超长/含控制字符）
     * @throws IllegalStateException    stdin 通道不可用或写入失败
     */
    public ConsoleEntry execute(long instanceId, String command) {
        String normalized = FvConsoleGuard.validate(command);
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        String auditCommand = FvConsoleGuard.maskForAudit(normalized);
        try {
            writeStdin(ctx, normalized);
            ConsoleEntry entry = new ConsoleEntry(System.currentTimeMillis(), auditCommand, true,
                    "命令已写入服务器 stdin（FXServer 控制台不回写命令输出，结果请到日志页查看）", false);
            record(instanceId, entry);
            log.info("[FiveM] 控制台命令已下发: instanceId={}, command={}", instanceId, auditCommand);
            return entry;
        } catch (RuntimeException e) {
            ConsoleEntry entry = new ConsoleEntry(System.currentTimeMillis(), auditCommand, false,
                    e.getMessage(), true);
            record(instanceId, entry);
            log.warn("[FiveM] 控制台命令下发失败: instanceId={}, command={}, error={}",
                    instanceId, auditCommand, e.getMessage());
            throw e;
        }
    }

    /**
     * 内部静默执行：不写命令历史（供仪表盘/资源页的周期探测使用）。
     *
     * @param instanceId 实例 ID
     * @param command    控制台命令
     */
    public void executeSilent(long instanceId, String command) {
        String normalized = FvConsoleGuard.validate(command);
        writeStdin(instanceContext.resolve(instanceId), normalized);
    }

    /**
     * 控制台通道是否可用：需要 docker 类部署（有 containerId）。
     *
     * @param instanceId 实例 ID
     * @return 可用返回 true
     */
    public boolean isAvailable(long instanceId) {
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        return ctx.isDocker() && ctx.hostId() != null;
    }

    /**
     * 查询命令历史（最新在前）。
     *
     * @param instanceId 实例 ID
     * @param limit      上限
     */
    public List<ConsoleEntry> history(long instanceId, int limit) {
        Deque<ConsoleEntry> deque = histories.get(instanceId);
        if (deque == null) {
            return List.of();
        }
        List<ConsoleEntry> snapshot;
        synchronized (deque) {
            snapshot = new ArrayList<>(deque);
        }
        List<ConsoleEntry> result = new ArrayList<>();
        for (int i = snapshot.size() - 1; i >= 0 && result.size() < limit; i--) {
            result.add(snapshot.get(i));
        }
        return result;
    }

    /**
     * 把命令写入容器主进程 stdin。
     * <p>
     * 命令 + {@code \n} 一起 base64 编码，远端只做 {@code base64 -d > /proc/1/fd/0}，
     * 不参与任何 shell 词法解析。
     */
    private void writeStdin(FvInstanceContext.Context ctx, String command) {
        if (ctx.hostId() == null) {
            throw new IllegalStateException("实例缺少主机信息，无法下发控制台命令");
        }
        if (!ctx.isDocker()) {
            throw new IllegalStateException(
                    "控制台通道不可用：当前实例不是 docker/compose 部署（无 containerId）。"
                            + "请改用平台容器终端，或等待 GPM Bridge 资源（二期）");
        }
        String payload = command + "\n";
        String base64 = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String remoteCommand = "docker exec -i " + shellQuote(ctx.containerId()) + " sh -lc "
                + shellQuote(String.format(STDIN_SCRIPT, ""))
                + " <<< " + shellQuote(base64);
        FileAccessService.CommandResult result =
                fileAccessService.executeCommand(ctx.hostId(), remoteCommand, EXEC_TIMEOUT_MS);
        if (!result.isSuccess()) {
            String detail = result.getError() == null || result.getError().isBlank()
                    ? result.getOutput() : result.getError();
            throw new IllegalStateException("控制台命令下发失败（退出码 "
                    + result.getExitCode() + "）: " + truncate(detail));
        }
    }

    /** 单引号安全包裹（命令里已剔除控制字符，此处再做一层防注入） */
    private static String shellQuote(String text) {
        return "'" + text.replace("'", "'\\''") + "'";
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200) + "...";
    }

    private void record(long instanceId, ConsoleEntry entry) {
        Deque<ConsoleEntry> deque = histories.computeIfAbsent(instanceId, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(entry);
            while (deque.size() > FivemConstants.CONSOLE_HISTORY_LIMIT) {
                deque.removeFirst();
            }
        }
    }

    /**
     * 控制台历史条目。
     *
     * @param timestamp 下发时间
     * @param command   已脱敏的命令
     * @param accepted  是否成功写入
     * @param message   说明/错误
     * @param error     是否失败
     */
    public record ConsoleEntry(long timestamp, String command, boolean accepted,
                               String message, boolean error) {
    }
}
