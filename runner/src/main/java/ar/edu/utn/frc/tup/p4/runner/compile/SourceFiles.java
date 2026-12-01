package ar.edu.utn.frc.tup.p4.runner.compile;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the Java sources of a project and writes them where {@code javac} reads them from.
 *
 * <p>The tree is walked without following links and hidden directories ({@code .git}) are skipped: a Java package
 * never lives in a directory that starts with a dot. A {@code module-info.java} is left out: the project is compiled on
 * the classpath, and a module declaration of the student would switch the compiler to modules and make it depend on
 * what the student declares.
 */
@SuppressWarnings("PMD.CommentSize")
final class SourceFiles {

    /** Extension of a Java source. */
    private static final String JAVA = ".java";

    /** Name of the file that declares a module. */
    private static final String MODULE_INFO = "module-info.java";

    private SourceFiles() {
    }

    /**
     * Lists the Java sources under a directory, in a stable order.
     * Note: files ending in .JAVA (uppercase) or other cases are ignored. A student on a case-insensitive
     * file system might get "no sources" if they misname their files.
     *
     * @param root directory with the project
     * @return the regular {@code .java} files, never a link and never {@code module-info.java}
     * @throws IOException if the tree cannot be read
     */
    static List<Path> find(Path root) throws IOException {
        List<Path> sources = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                boolean hidden = !dir.equals(root) && dir.getFileName().toString().startsWith(".");
                return hidden ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString();
                if (attrs.isRegularFile() && name.endsWith(JAVA) && !MODULE_INFO.equals(name)) {
                    sources.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        sources.sort(null);
        return List.copyOf(sources);
    }

    /**
     * Checks if there are files that would be valid Java sources but have wrong case extensions (e.g. .JAVA).
     *
     * @param root directory with the project
     * @return true if there are files with wrong case extensions
     * @throws IOException if the tree cannot be read
     */
    static boolean hasWrongCaseJavaFiles(Path root) throws IOException {
        boolean[] found = new boolean[1];
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                boolean hidden = !dir.equals(root) && dir.getFileName().toString().startsWith(".");
                return hidden ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString();
                if (attrs.isRegularFile() && !name.endsWith(JAVA) && name.toLowerCase(java.util.Locale.ROOT).endsWith(JAVA)) {
                    found[0] = true;
                    return FileVisitResult.TERMINATE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return found[0];
    }

    /**
     * Looks for a path that could break the argument file: a double quote closes the quoting and a control character
     * (a line break, a tab) splits the argument, so a name like {@code Hack" -proc:only ".java} could add options to
     * the compiler. No honest project has such a name.
     *
     * @param source a source file
     * @return a message naming the problem, or {@code null} when the name is safe to write
     */
    static String unsafeName(Path source) {
        String path = source.toString();
        if (path.indexOf('"') >= 0 || path.chars().anyMatch(Character::isISOControl)) {
            String shown = path.chars().mapToObj(c -> Character.isISOControl(c) ? "?" : Character.toString(c))
                    .collect(java.util.stream.Collectors.joining());
            return "a source file name has a quote or a control character and is refused: " + shown;
        }
        return null;
    }

    /**
     * Writes the sources in an argument file, one quoted path per line, so the length of the command line does not
     * depend on how many files the project has.
     *
     * @param sources the files to compile
     * @param file    where to write the list
     * @throws IOException if the file cannot be written
     */
    static void writeArgumentFile(List<Path> sources, Path file) throws IOException {
        List<String> lines = new ArrayList<>();
        for (Path source : sources) {
            String path = source.toAbsolutePath().toString().replace("\\", "\\\\").replace("\"", "\\\"");
            lines.add('"' + path + '"');
        }
        Files.write(file, lines);
    }
}
