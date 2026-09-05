package io.github.chance722.modelgen.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 幂等写入器：内容相同不覆盖（保持 mtime）。
 *
 * <p>starter 在服务启动时运行、无交互输入，因此不做任何询问：
 * 内容相同 → 跳过（保持 mtime 不变）；内容不同 → 直接覆盖。所有动作记录在 {@link WriteResult}，
 * 由调用方（Runner）统一打日志。
 */
public final class SafeFileWriter {

    public static final class WriteResult {
        private final List<String> created = new ArrayList<>();
        private final List<String> updated = new ArrayList<>();
        private final List<String> skipped = new ArrayList<>();

        public List<String> created() {
            return created;
        }

        public List<String> updated() {
            return updated;
        }

        public List<String> skipped() {
            return skipped;
        }

        public int total() {
            return created.size() + updated.size() + skipped.size();
        }
    }

    /**
     * 把 {@code files}（key 为相对 outputDir 的路径，value 为文件内容）幂等写入。
     *
     * @param outputDir 输出根目录
     * @param files     相对路径 → 内容
     * @return 写入结果统计
     */
    public WriteResult write(Path outputDir, Map<String, String> files) throws IOException {
        WriteResult result = new WriteResult();
        if (files == null || files.isEmpty()) {
            return result;
        }
        // 稳定顺序写入，便于观察
        for (Map.Entry<String, String> entry : new TreeMap<>(files).entrySet()) {
            Path target = outputDir.resolve(entry.getKey()).normalize();
            // 防路径遍历：必须仍在 outputDir 内
            if (!target.startsWith(outputDir.normalize())) {
                throw new IOException("非法输出路径: " + entry.getKey());
            }
            byte[] incoming = entry.getValue().getBytes(StandardCharsets.UTF_8);
            String relative = entry.getKey();
            if (Files.exists(target)) {
                byte[] existing = Files.readAllBytes(target);
                if (java.util.Arrays.equals(existing, incoming)) {
                    result.skipped.add(relative);
                    continue;
                }
                Files.write(target, incoming);
                result.updated.add(relative);
            } else {
                Files.createDirectories(target.getParent());
                Files.write(target, incoming);
                result.created.add(relative);
            }
        }
        return result;
    }
}
