package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.net.URI;
import java.util.regex.Pattern;

/** The rules for the paths of a manifest and the one way to build a URL. */
public final class ApiPaths {

    /** Most characters of a path. */
    static final int MAX_LENGTH = 256;

    /** Segments of safe characters, each led by a slash. */
    private static final Pattern SAFE = Pattern.compile("(/[A-Za-z0-9._~-]+)+");

    private ApiPaths() {
    }

    /**
     * Appends an API path to the API base URL by plain concatenation.
     *
     * @param base the API base URL, without trailing slash
     * @param path an absolute API path from the manifest
     * @return {@code base + path}
     */
    public static URI url(URI base, String path) {
        // Never use URI.resolve here: a path that starts with a slash replaces
        // the whole path of the base, so resolving /grading-jobs/42/manifest
        // against https://dom/api/sandbox/public loses /api/sandbox/public.
        // AgentConfig guarantees the base has no trailing slash.
        return URI.create(base + path);
    }

    /**
     * Tells whether the path may be appended to the API base URL.
     *
     * @param path the candidate, never null
     * @return true for a plain absolute path with no dot segment
     */
    static boolean isSafe(String path) {
        if (path.length() > MAX_LENGTH || !SAFE.matcher(path).matches()) {
            return false;
        }
        for (String segment : path.substring(1).split("/")) {
            if (".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Tells whether the path belongs to the job and names something in it.
     *
     * @param path  a path that is already safe
     * @param jobId the job id of the manifest
     * @return true when it starts with {@code /grading-jobs/{jobId}/} and goes on
     */
    static boolean isOfJob(String path, String jobId) {
        String prefix = "/grading-jobs/" + jobId + "/";
        return path.startsWith(prefix) && path.length() > prefix.length();
    }

    /**
     * Tells whether the text is a relative folder inside an archive.
     *
     * @param folder the candidate, never null
     * @return true for slash-separated names with no dot segment or edge slash
     */
    static boolean isSafeFolder(String folder) {
        if (folder.isEmpty() || folder.length() > MAX_LENGTH || folder.indexOf('\\') >= 0
                || folder.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        for (String segment : folder.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }
}
