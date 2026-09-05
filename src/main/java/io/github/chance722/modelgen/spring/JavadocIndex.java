package io.github.chance722.modelgen.spring;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.javadoc.Javadoc;
import com.github.javaparser.javadoc.description.JavadocDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 用 JavaParser 解析 Controller 源码，提取方法 Javadoc 的说明文字作为接口中文注释。
 *
 * <p>反射只能拿到字节码，Javadoc 只存在于源码；因此需要源码目录。
 * 只提取 Javadoc 的「说明段」（跳过 @param/@return 等标签行、跳过空行后剩余的第一段）。
 * 懒加载：仅当 source-root 存在且首次访问时才解析，避免拖慢启动。
 */
public final class JavadocIndex {

    private static final Logger log = LoggerFactory.getLogger(JavadocIndex.class);

    private final Path sourceRoot;
    private final Map<String, Map<String, String>> classMethodComments = new HashMap<>();
    private volatile boolean loaded = false;

    public JavadocIndex(Path sourceRoot) {
        this.sourceRoot = sourceRoot;
    }

    /**
     * 查询某类某方法的 Javadoc 说明；找不到返回空串。
     */
    public String comment(String className, String methodName) {
        ensureLoaded();
        Map<String, String> methods = classMethodComments.get(className);
        if (methods == null) {
            return "";
        }
        String c = methods.get(methodName);
        return c == null ? "" : c;
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (this) {
            if (loaded) {
                return;
            }
            if (sourceRoot == null || !Files.isDirectory(sourceRoot)) {
                loaded = true;
                return;
            }
            parseTree(sourceRoot);
            loaded = true;
        }
    }

    private void parseTree(Path root) {
        ParserConfiguration config = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
        JavaParser parser = new JavaParser(config);
        try (Stream<Path> paths = Files.walk(root)) {
            paths.filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> parseFile(parser, p));
        } catch (IOException e) {
            log.warn("[modelgen] source Javadoc scan failed: {}", e.toString());
        }
    }

    private void parseFile(JavaParser parser, Path file) {
        try {
            ParseResult<CompilationUnit> result = parser.parse(file);
            if (!result.isSuccessful() || result.getResult().isEmpty()) {
                return;
            }
            CompilationUnit cu = result.getResult().get();
            for (TypeDeclaration<?> type : cu.getTypes()) {
                String className = type.getNameAsString();
                Map<String, String> methods = classMethodComments.computeIfAbsent(className, k -> new HashMap<>());
                for (MethodDeclaration method : type.getMethods()) {
                    method.getJavadoc().map(Javadoc::getDescription)
                            .map(JavadocDescription::toText)
                            .map(JavadocIndex::firstParagraph)
                            .filter(s -> !s.isBlank())
                            .ifPresent(desc -> methods.put(method.getNameAsString(), desc.trim()));
                }
            }
        } catch (Exception e) {
            log.warn("[modelgen] parse {} failed: {}", file, e.toString());
        }
    }

    /** 取 Javadoc 描述的第一段（空行分隔），即接口的一句话说明。 */
    private static String firstParagraph(String description) {
        String[] lines = description.split("\n");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (sb.length() > 0) {
                    break;
                }
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(trimmed);
        }
        return sb.toString();
    }
}
