package fun.sakuraspark.sakuraupdater.utils;

import fun.sakuraspark.sakuraupdater.config.DataConfig.Data;
import fun.sakuraspark.sakuraupdater.config.DataConfig.FileData;
import fun.sakuraspark.sakuraupdater.config.DataConfig.PathData;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 一次检查的结果。保留服务端原始清单，禁用后缀只用于本地文件。 */
public final class ClientUpdatePlan {
    private static final Logger LOGGER = LoggerFactory.getLogger(ClientUpdatePlan.class);
    private static final String DISABLED = ".disabled";

    public final List<FileData> downloads = new ArrayList<>();
    public final Set<File> deletions = new LinkedHashSet<>();
    private final Set<File> obsoleteDisabled = new LinkedHashSet<>();
    private final Set<File> listed = new HashSet<>();
    private final Map<File, Set<String>> disabledIdsByDirectory = new HashMap<>();

    public ClientUpdatePlan(Data latest, @Nullable Data current) {
        for (PathData path : latest.paths) {
            if ("mirror".equals(path.model) || "push".equals(path.model)) {
                for (FileData entry : path.files) {
                    listed.add(new File(entry.targetPath));
                }
            }
        }
        for (PathData path : latest.paths) {
            boolean mirror = "mirror".equals(path.model);
            if (!mirror && !"push".equals(path.model)) {
                LOGGER.warn("Unknown sync mode: {}", path.model);
                continue;
            }
            Set<File> previous = mirror ? Set.of() : previousFiles(current, latest.version, path.targetPath);
            for (File local : FileUtils.getAllFiles(new File(path.targetPath))) {
                checkRemoval(local, mirror, previous);
            }
            for (FileData entry : path.files) {
                File installed = resolveTarget(new File(entry.targetPath), null);
                if (!installed.isFile() || !entry.md5.equalsIgnoreCase(MD5.calculateMD5(installed))) {
                    downloads.add(entry);
                }
            }
        }
    }

    // push 只清理上一个版本管理过的文件，保留玩家自己安装的额外模组。
    private static Set<File> previousFiles(@Nullable Data current, String latestVersion, String directory) {
        if (current == null || current.paths == null || current.version == null || current.version.equals(latestVersion)) {
            return Set.of();
        }
        Set<File> files = new HashSet<>();
        for (PathData old : current.paths) {
            if (directory.equals(old.targetPath) && old.files != null) {
                for (FileData entry : old.files) {
                    files.add(new File(entry.targetPath));
                }
            }
        }
        return files;
    }

    private void checkRemoval(File local, boolean mirror, Set<File> previous) {
        if (listed.contains(local)) {
            return;
        }
        if (!local.getName().endsWith(".jar.disabled")) {
            if (mirror || previous.contains(local)) {
                deletions.add(local);
            }
            return;
        }
        String path = local.getPath();
        File enabled = new File(path.substring(0, path.length() - DISABLED.length()));
        // 同时存在两份时，以玩家实际启用的文件为准。
        boolean hasEnabledCopy = enabled.exists();
        if (!hasEnabledCopy) {
            if (listed.contains(enabled)) {
                return;
            }
            disabledIdsByDirectory.computeIfAbsent(local.getParentFile(), key -> new HashSet<>())
                    .addAll(ModIds.read(local));
        }
        if (mirror || previous.contains(local) || (!hasEnabledCopy && previous.contains(enabled))) {
            obsoleteDisabled.add(local);
        }
    }

    /** 检查时按文件名识别；下载校验通过后再读临时文件的 Mod ID，决定改名后的禁用状态。 */
    public File resolveTarget(File target, @Nullable File verifiedDownload) {
        if (!target.getName().endsWith(".jar") || target.exists()) {
            return target;
        }
        File disabled = new File(target + DISABLED);
        if (listed.contains(disabled)) {
            return target;
        }
        if (disabled.isFile()) {
            return disabled;
        }
        Set<String> ids = disabledIdsByDirectory.get(target.getParentFile());
        if (verifiedDownload != null && ids != null && !ids.isEmpty()
                && !Collections.disjoint(ids, ModIds.read(verifiedDownload))) {
            return disabled;
        }
        return target;
    }

    public int removalCount() {
        return deletions.size() + obsoleteDisabled.size();
    }

    /** 旧文件也是重试时识别禁用状态的依据，整批下载成功前要保留。 */
    public int removeObsoleteDisabled() {
        int failures = 0;
        for (File file : obsoleteDisabled) {
            try {
                Files.deleteIfExists(file.toPath());
            } catch (IOException e) {
                LOGGER.error("Failed to remove obsolete disabled mod: {}", file, e);
                failures++;
            }
        }
        return failures;
    }
}
