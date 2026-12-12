package fun.sakuraspark.sakuraupdater.utils;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 只读取顶层模组声明，依赖和内嵌的 jar 不参与匹配。 */
final class ModIds {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModIds.class);
    private static final int MAX_METADATA_SIZE = 1024 * 1024;
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_-]*");
    private static final List<String> DESCRIPTORS = List.of(
            "META-INF/neoforge.mods.toml", "META-INF/mods.toml", "fabric.mod.json");

    static Set<String> read(File file) {
        try (ZipFile jar = new ZipFile(file)) {
            for (String name : DESCRIPTORS) {
                ZipEntry entry = jar.getEntry(name);
                if (entry == null || entry.getSize() > MAX_METADATA_SIZE) {
                    continue;
                }
                try (var input = jar.getInputStream(entry)) {
                    byte[] bytes = input.readNBytes(MAX_METADATA_SIZE + 1);
                    if (bytes.length > MAX_METADATA_SIZE) {
                        continue;
                    }
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    Set<String> ids = parse(name, text);
                    if (!ids.isEmpty()) {
                        return ids;
                    }
                } catch (RuntimeException e) {
                    LOGGER.debug("Cannot parse {} in {}", name, file, e);
                }
            }
        } catch (IOException e) {
            LOGGER.debug("Cannot read mod metadata from {}", file, e);
        }
        return Set.of();
    }

    private static Set<String> parse(String name, String text) {
        Set<String> ids = new HashSet<>();
        if (name.endsWith(".toml")) {
            List<UnmodifiableConfig> mods = new TomlParser().parse(text).getOrElse("mods", List.of());
            for (UnmodifiableConfig mod : mods) {
                addId(ids, mod.get("modId"));
            }
        } else {
            var id = JsonParser.parseString(text).getAsJsonObject().get("id");
            if (id != null && id.isJsonPrimitive() && id.getAsJsonPrimitive().isString()) {
                addId(ids, id.getAsString());
            }
        }
        return ids;
    }

    private static void addId(Set<String> ids, Object value) {
        if (value instanceof String id && MOD_ID.matcher(id).matches()) {
            ids.add(id);
        }
    }
}
