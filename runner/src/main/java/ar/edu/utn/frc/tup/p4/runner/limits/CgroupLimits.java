package ar.edu.utn.frc.tup.p4.runner.limits;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalLong;

/**
 * Reads limits from the cgroup v2 unified hierarchy.
 */
@SuppressWarnings("PMD.AvoidCatchingGenericException")
public class CgroupLimits {

    /** Value representing unlimited limit in cgroup files. */
    private static final String MAX_VALUE = "max";

    /** Expected number of space-separated parts in cpu.max. */
    private static final int CPU_MAX_PARTS_COUNT = 2;

    /** The cgroup root path. */
    private final Path root;

    /**
     * @param rootPath the cgroup root path, e.g., /sys/fs/cgroup
     */
    public CgroupLimits(Path rootPath) {
        this.root = rootPath;
    }

    /**
     * @return the default instance for /sys/fs/cgroup
     */
    public static CgroupLimits defaultRoot() {
        return new CgroupLimits(Path.of("/sys/fs/cgroup"));
    }

    /**
     * Reads memory.max.
     *
     * @return the memory limit
     */
    public LimitValue<Long> readMemoryMax() {
        return readLongLimit("memory.max");
    }

    /**
     * Reads pids.max.
     *
     * @return the pids limit
     */
    public LimitValue<Long> readPidsMax() {
        return readLongLimit("pids.max");
    }

    /**
     * Reads cpu.max.
     *
     * @return the CPUs limit (quota / period)
     */
    public LimitValue<Double> readCpuMax() {
        Path file = root.resolve("cpu.max");
        String content;
        try {
            content = Files.readString(file).trim();
        } catch (IOException e) {
            return new LimitValue.Unknown<>("Cannot read " + file + ": " + e.getMessage());
        }

        try {
            String[] parts = content.split("\\s+");
            if (parts.length != CPU_MAX_PARTS_COUNT) {
                return new LimitValue.Unknown<>("Invalid format in cpu.max: " + content);
            }
            if (MAX_VALUE.equals(parts[0])) {
                return new LimitValue.Unlimited<>();
            }
            long quota = Long.parseLong(parts[0]);
            long period = Long.parseLong(parts[1]);
            if (period <= 0) {
                return new LimitValue.Unknown<>("Invalid period in cpu.max: " + parts[1]);
            }
            if (quota <= 0) {
                return new LimitValue.Unknown<>("Invalid quota in cpu.max: " + parts[0]);
            }
            return new LimitValue.Limited<>((double) quota / period);
        } catch (Exception e) {
            return new LimitValue.Unknown<>("Error parsing cpu.max: " + e.getMessage());
        }
    }

    /**
     * Reads the cumulative CPU stall time in microseconds from {@code cpu.pressure} (cgroup v2 PSI).
     *
     * @return the total stall time in microseconds, or empty if the file is missing or unreadable
     */
    public OptionalLong readCpuPressureTotal() {
        Path file = root.resolve("cpu.pressure");
        try {
            String content = Files.readString(file).trim();
            return parsePressureContent(content);
        } catch (IOException e) {
            return OptionalLong.empty();
        }
    }

    private static OptionalLong parsePressureContent(String content) {
        for (String line : content.split("\\R")) {
            OptionalLong parsed = parsePressureLine(line.trim());
            if (parsed.isPresent()) {
                return parsed;
            }
        }
        return OptionalLong.empty();
    }

    private static OptionalLong parsePressureLine(String line) {
        if (!line.startsWith("some ")) {
            return OptionalLong.empty();
        }
        for (String part : line.split("\\s+")) {
            if (part.startsWith("total=")) {
                try {
                    return OptionalLong.of(Long.parseLong(part.substring("total=".length())));
                } catch (NumberFormatException e) {
                    return OptionalLong.empty();
                }
            }
        }
        return OptionalLong.empty();
    }

    private LimitValue<Long> readLongLimit(String filename) {
        Path file = root.resolve(filename);
        String content;
        try {
            content = Files.readString(file).trim();
        } catch (IOException e) {
            return new LimitValue.Unknown<>("Cannot read " + file + ": " + e.getMessage());
        }

        try {
            if (MAX_VALUE.equals(content)) {
                return new LimitValue.Unlimited<>();
            }
            long value = Long.parseLong(content);
            if (value < 0) {
                return new LimitValue.Unknown<>("Negative value in " + filename + ": " + content);
            }
            return new LimitValue.Limited<>(value);
        } catch (Exception e) {
            return new LimitValue.Unknown<>("Error parsing " + filename + ": " + e.getMessage());
        }
    }
}
