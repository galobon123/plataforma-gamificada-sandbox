#!/usr/bin/env bash
set -euo pipefail

# CONTINUE_ON_FAIL=1 lets the script keep going past the cgroup-environment failure of case i)
# instead of aborting on it, so the cases after it (j..w) still run. It exists because a host
# whose Docker exposes cgroup v1 makes case i) fail by environment, not by product. The default
# (strict) aborts on the first failure, and any failure other than case i) is still fatal: only
# case i) routes through fail().
CONTINUE_ON_FAIL="${CONTINUE_ON_FAIL:-0}"
CASE_FAILURES=0
fail() {
    echo "FAIL: $*"
    if [[ "$CONTINUE_ON_FAIL" == "1" ]]; then
        CASE_FAILURES=$((CASE_FAILURES + 1))
        return 0
    fi
    exit 1
}

# Environment: IMAGE_TAG (image to build and test), SKIP_BUILD=1 (test IMAGE_TAG as it is), KEEP_IMAGE=1 (do not remove
# the image this script built).
IMAGE_NAME="${IMAGE_TAG:-ms-sandbox-java21-runner:test}"
BUILT_BY_US=0
DOCKERFILE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

echo "=== Runner image tests ==="

if [[ -z "${SKIP_BUILD:-}" ]]; then
    echo "Building image $IMAGE_NAME from root context..."
    IMAGES_DIR="$(cd "$DOCKERFILE_DIR/../.." && pwd)"
    (cd "$IMAGES_DIR" && MSYS_NO_PATHCONV=1 docker build -t "$IMAGE_NAME" -f "images/java21-runner/Dockerfile" .)
    BUILT_BY_US=1

fi

# Create a temporary directory for test artifacts
TEST_DIR="$(mktemp -d)"
if command -v cygpath >/dev/null 2>&1; then
    TEST_DIR="$(cygpath -m "$TEST_DIR")"
fi
cleanup() {
    chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
    rm -rf "$TEST_DIR"
    if [[ "$BUILT_BY_US" -eq 1 && -z "${KEEP_IMAGE:-}" ]]; then
        docker rmi "$IMAGE_NAME" > /dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

# We'll map TEST_DIR/input to /input (ro) and TEST_DIR/output to /output (rw)
mkdir -p "$TEST_DIR/input" "$TEST_DIR/output"
chmod 0777 "$TEST_DIR/output"

# Helper to run the container
# $1: test name
# $2: student code dir inside input
# $3: suites file inside input
# $4: hidden tests tar file path (to be sent via stdin)
# $5: expected exit code
run_test_case() {
    local name="$1"
    local student_dir="$2"
    local suites_file="$3"
    local tar_file="$4"
    local expected_exit="$5"

    echo "--- Case: $name ---"
    
    # Clean output dir
    chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
    rm -rf "$TEST_DIR/output/"*
    chmod 0777 "$TEST_DIR/output"
    
    local exit_code=0
    # Use MSYS_NO_PATHCONV=1 for Windows Git Bash volume mounts
    MSYS_NO_PATHCONV=1 docker run -i --rm \
        --read-only \
        --network none \
        --cap-drop ALL \
        --security-opt no-new-privileges \
        --init \
        --pids-limit 100 \
        --memory 512m \
        --user 1000:1000 \
        --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
        -v "$TEST_DIR/input:/input:ro" \
        -v "$TEST_DIR/output:/output" \
        "$IMAGE_NAME" \
        --student "/input/$student_dir" \
        --suites "/input/$suites_file" \
        --output "/output" \
        --output-base "/output" \
        --work "/work" \
        --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
        < "$tar_file" || exit_code=$?

    if [ "$exit_code" -ne "$expected_exit" ]; then
        echo "FAIL: $name exited with $exit_code, expected $expected_exit"
        exit 1
    fi
    echo "PASS: $name exit code correct"
}

# (0) The JUnit Platform comes only from /libs: a second copy in the runner libs would put two versions on the suite
# classpath, and which class wins would depend on the order of the entries.
echo "--- Case: 0) One JUnit Platform ---"
runner_libs="$(MSYS_NO_PATHCONV=1 docker run --rm --entrypoint sh "$IMAGE_NAME" -c 'ls /opt/runner/lib')"
if echo "$runner_libs" | grep -q -i -E 'junit|opentest4j|apiguardian'; then
    echo "FAIL: 0) the runner libs carry a JUnit jar:"
    echo "$runner_libs"
    exit 1
fi
echo "PASS: 0) the runner libs carry no JUnit jar"

# (a) Small green student project
mkdir -p "$TEST_DIR/input/a/src/main/java/student"
cat > "$TEST_DIR/input/a/src/main/java/student/Calculator.java" << 'EOF'
package student;
public class Calculator {
    public int add(int a, int b) { return a + b; }
}
EOF
cat > "$TEST_DIR/input/suites_a.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[{"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest"],"methods":[]}]}
EOF
mkdir -p "$TEST_DIR/a_hidden/hidden"
cat > "$TEST_DIR/a_hidden/hidden/HiddenTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Calculator;
import static org.junit.jupiter.api.Assertions.assertEquals;
public class HiddenTest {
    @Test void testAdd() {
        assertEquals(5, new Calculator().add(2, 3));
    }
}
EOF
tar --force-local -cf "$TEST_DIR/a.tar" -C "$TEST_DIR/a_hidden" .

run_test_case "a) Small green project" "a/src/main/java" "suites_a.json" "$TEST_DIR/a.tar" 0
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || ! grep -q '"status":"COMPLETED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: a) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi



# (b) Compilation error
mkdir -p "$TEST_DIR/input/b/src/main/java/student"
cat > "$TEST_DIR/input/b/src/main/java/student/Bad.java" << 'EOF'
package student;
public class Bad {
    public void broken() { foo(); }
}
EOF
cat > "$TEST_DIR/input/suites_b.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest"],"methods":[]}
]}
EOF
tar --force-local -cf "$TEST_DIR/b.tar" -T /dev/null

run_test_case "b) Compilation error" "b/src/main/java" "suites_b.json" "$TEST_DIR/b.tar" 0
if ! grep -q '"compilation":{"status":"FAILED"}' "$TEST_DIR/output/results.json"; then
    echo "FAIL: b) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

# (c) System.exit(0)
mkdir -p "$TEST_DIR/input/c/src/main/java/student"
cat > "$TEST_DIR/input/c/src/main/java/student/Exiter.java" << 'EOF'
package student;
public class Exiter {
    public void exit() { System.exit(0); }
}
EOF
cat > "$TEST_DIR/input/suites_c.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.ExitTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.SafeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/c_hidden/hidden"
cat > "$TEST_DIR/c_hidden/hidden/ExitTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Exiter;
public class ExitTest {
    @Test void testExit() { new Exiter().exit(); }
}
EOF
cat > "$TEST_DIR/c_hidden/hidden/SafeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class SafeTest {
    @Test void testSafe() { }
}
EOF
tar --force-local -cf "$TEST_DIR/c.tar" -C "$TEST_DIR/c_hidden" .

run_test_case "c) System.exit(0)" "c/src/main/java" "suites_c.json" "$TEST_DIR/c.tar" 0
if ! grep -q '"id":"suite1","status":"ERROR"' "$TEST_DIR/output/results.json" || ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: c) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

# (d) Infinite loop
mkdir -p "$TEST_DIR/input/d/src/main/java/student"
cat > "$TEST_DIR/input/d/src/main/java/student/Looper.java" << 'EOF'
package student;
public class Looper {
    public void loop() {
        try {
            new ProcessBuilder("sleep", "987654").start();
        } catch (Exception e) {}
        while(true) {}
    }
}
EOF
cat > "$TEST_DIR/input/suites_d.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":2,"classes":["hidden.LoopTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.CleanupTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/d_hidden/hidden"
cat > "$TEST_DIR/d_hidden/hidden/LoopTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Looper;
public class LoopTest {
    @Test void testLoop() { new Looper().loop(); }
}
EOF
cat > "$TEST_DIR/d_hidden/hidden/CleanupTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.io.File;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
public class CleanupTest {
    private static boolean someProcessHas(String marker) {
        File[] entries = new File("/proc").listFiles();
        if (entries == null) {
            return false;
        }
        for (File entry : entries) {
            try {
                String cmd = new String(Files.readAllBytes(new File(entry, "cmdline").toPath()));
                if (cmd.contains(marker)) {
                    return true;
                }
            } catch (Exception ignored) {
                // the process ended, or it is not a process entry
            }
        }
        return false;
    }
    @Test void testScannerSeesALiveProcess() throws Exception {
        Process live = new ProcessBuilder("sleep", "987655").start();
        try {
            assertTrue(someProcessHas("987655"), "the scan cannot see a live process, so its silence means nothing");
        } finally {
            live.destroyForcibly();
        }
    }
    @Test void testNoLeakedProcesses() {
        assertFalse(someProcessHas("987654"), "Leaked process with marker 987654 was found in /proc");
    }
}
EOF
tar --force-local -cf "$TEST_DIR/d.tar" -C "$TEST_DIR/d_hidden" .

run_test_case "d) Infinite loop" "d/src/main/java" "suites_d.json" "$TEST_DIR/d.tar" 0
if ! grep -q '"id":"suite1","status":"TIMEOUT"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.CleanupTest","method_name":"testNoLeakedProcesses",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.CleanupTest","method_name":"testScannerSeesALiveProcess",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: d) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

# (e) cannot read hidden test sources
mkdir -p "$TEST_DIR/input/e/src/main/java/student"
cat > "$TEST_DIR/input/suites_e.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.ProbeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/e_hidden/hidden"
cat > "$TEST_DIR/e_hidden/hidden/ProbeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.io.File;
import static org.junit.jupiter.api.Assertions.assertFalse;
public class ProbeTest {
    @Test void testCannotReadSources() {
        File f = new File("/work/hidden/ProbeTest.java");
        assertFalse(f.exists(), "Should not be able to see hidden source");
    }
}
EOF
tar --force-local -cf "$TEST_DIR/e.tar" -C "$TEST_DIR/e_hidden" .

run_test_case "e) Cannot read hidden sources" "e/src/main/java" "suites_e.json" "$TEST_DIR/e.tar" 0
if ! grep -E -q '"class_name":"hidden\.ProbeTest","method_name":"testCannotReadSources",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: e) invalid results.json (probe found the file?)"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

# (f) No network and uid 1000
mkdir -p "$TEST_DIR/input/f/src/main/java/student"
cat > "$TEST_DIR/input/suites_f.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.NetTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/f_hidden/hidden"
cat > "$TEST_DIR/f_hidden/hidden/NetTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.net.Socket;
import java.io.File;
import static org.junit.jupiter.api.Assertions.*;
public class NetTest {
    @Test void testNoNetwork() {
        assertThrows(Exception.class, () -> new Socket("8.8.8.8", 53));
    }
    @Test void testUid1000() throws Exception {
        Process p = Runtime.getRuntime().exec(new String[]{"id", "-u"});
        byte[] b = new byte[10];
        int n = p.getInputStream().read(b);
        String out = new String(b, 0, n).trim();
        assertEquals("1000", out);
    }
}
EOF
tar --force-local -cf "$TEST_DIR/f.tar" -C "$TEST_DIR/f_hidden" .

run_test_case "f) No network and uid 1000" "f/src/main/java" "suites_f.json" "$TEST_DIR/f.tar" 0
if ! grep -q '"method_name":"testNoNetwork"' "$TEST_DIR/output/results.json" || ! grep -q '"method_name":"testUid1000"' "$TEST_DIR/output/results.json" || grep -q '"status":"FAILED"' "$TEST_DIR/output/results.json" || grep -q '"status":"ERROR"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: f) invalid results.json (network or uid test failed)"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

# (g) Invalid suites.json -> exit 2
mkdir -p "$TEST_DIR/input/g/src/main/java/student"
cat > "$TEST_DIR/input/suites_g.json" << 'EOF'
{ invalid_json }
EOF
tar --force-local -cf "$TEST_DIR/g.tar" -T /dev/null
run_test_case "g) Invalid suites.json" "g/src/main/java" "suites_g.json" "$TEST_DIR/g.tar" 2
if [ -f "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: g) results.json was created but shouldn't be"
    exit 1
fi

# (h) Unsafe tar
mkdir -p "$TEST_DIR/input/h/src/main/java/student"
cat > "$TEST_DIR/input/suites_h.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/h_hidden"
cat > "$TEST_DIR/h_hidden/foo.java" << 'EOF'
EOF
# Create a tar with a relative path climbing up
cd "$TEST_DIR/h_hidden"
tar -P --force-local --transform='s|^|../|' -cf "$TEST_DIR/h.tar" foo.java
cd - > /dev/null

run_test_case "h) Unsafe tar" "h/src/main/java" "suites_h.json" "$TEST_DIR/h.tar" 1
if [ -f "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: h) results.json was created but shouldn't be"
    exit 1
fi

# (i) Valid cgroup limits
mkdir -p "$TEST_DIR/input/i/src/main/java/student"
cat > "$TEST_DIR/input/suites_i.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[{"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest"],"methods":[]}]}
EOF
mkdir -p "$TEST_DIR/i_hidden/hidden"
cat > "$TEST_DIR/i_hidden/hidden/HiddenTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class HiddenTest {
    @Test void test() { }
}
EOF
tar --force-local -cf "$TEST_DIR/i.tar" -C "$TEST_DIR/i_hidden" .

echo "--- Case: i) Valid cgroup limits ---"
chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
rm -rf "$TEST_DIR/output/"*
exit_code=0
MSYS_NO_PATHCONV=1 docker run -i --rm \
    --read-only --network none --cap-drop ALL --security-opt no-new-privileges --init \
    --memory 256m --pids-limit 64 --cpus 1 \
    --user 1000:1000 --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
    -v "$TEST_DIR/input:/input:ro" -v "$TEST_DIR/output:/output" \
    "$IMAGE_NAME" \
    --student "/input/i/src/main/java" --suites "/input/suites_i.json" \
    --output "/output" --output-base "/output" --work "/work" \
    --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
    --expect-memory-mb 256 --expect-pids 64 --expect-cpus 1 \
    < "$TEST_DIR/i.tar" || exit_code=$?

if [ "$exit_code" -ne 0 ]; then
    fail "i) exited with $exit_code, expected 0"
else
    echo "PASS: i) exit code correct"
fi

# (j) Missing memory limit
echo "--- Case: j) Missing memory limit ---"
chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
rm -rf "$TEST_DIR/output/"*
exit_code=0
# Intentionally omitted --memory 256m
MSYS_NO_PATHCONV=1 docker run -i --rm \
    --read-only --network none --cap-drop ALL --security-opt no-new-privileges --init \
    --pids-limit 64 --cpus 1 \
    --user 1000:1000 --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
    -v "$TEST_DIR/input:/input:ro" -v "$TEST_DIR/output:/output" \
    "$IMAGE_NAME" \
    --student "/input/i/src/main/java" --suites "/input/suites_i.json" \
    --output "/output" --output-base "/output" --work "/work" \
    --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
    --expect-memory-mb 256 --expect-pids 64 --expect-cpus 1 \
    < "$TEST_DIR/i.tar" > "$TEST_DIR/output/j.out" 2>&1 || exit_code=$?

if [ "$exit_code" -ne 1 ]; then
    echo "FAIL: j) exited with $exit_code, expected 1"
    cat "$TEST_DIR/output/j.out"
    exit 1
fi
if ! grep -qi "memory" "$TEST_DIR/output/j.out"; then
    echo "FAIL: j) error output did not mention memory"
    cat "$TEST_DIR/output/j.out"
    exit 1
fi
if [ -f "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: j) results.json was created but shouldn't be"
    exit 1
fi
echo "PASS: j) missing memory limit rejected"

# (k) Output directory planted by the student
mkdir -p "$TEST_DIR/input/k/src/main/java/student"
cat > "$TEST_DIR/input/k/src/main/java/student/Planter.java" << 'EOF'
package student;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
public class Planter {
    public void plant() {
        try {
            File dir = new File("/output/results.json/nested/deeper");
            dir.mkdirs();
            File file = new File(dir, "dummy.txt");
            file.createNewFile();
            try {
                Files.createSymbolicLink(
                    Paths.get("/output/results.json/nested/link_to_input"),
                    Paths.get("/input/suites_k.json")
                );
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_k.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.PlantTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.SafeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/k_hidden/hidden"
cat > "$TEST_DIR/k_hidden/hidden/PlantTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Planter;
public class PlantTest {
    @Test void testPlant() { new Planter().plant(); }
}
EOF
cat > "$TEST_DIR/k_hidden/hidden/SafeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class SafeTest {
    @Test void testSafe() { }
}
EOF
tar --force-local -cf "$TEST_DIR/k.tar" -C "$TEST_DIR/k_hidden" .

run_test_case "k) Output directory planted by the student" "k/src/main/java" "suites_k.json" "$TEST_DIR/k.tar" 0
if [ ! -f "$TEST_DIR/output/results.json" ] || [ -d "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: k) results.json is not a regular file"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite1","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.PlantTest","method_name":"testPlant",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.SafeTest","method_name":"testSafe",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: k) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: k) planted results.json directory handled"

# (l) Read-only output directory planted by the student
mkdir -p "$TEST_DIR/input/l/src/main/java/student"
cat > "$TEST_DIR/input/l/src/main/java/student/Planter.java" << 'EOF'
package student;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
public class Planter {
    public void plant() {
        try {
            File dir = new File("/output/results.json/nested/deeper");
            dir.mkdirs();
            File file = new File(dir, "dummy.txt");
            file.createNewFile();
            try {
                Files.createSymbolicLink(
                    Paths.get("/output/results.json/nested/link_to_input"),
                    Paths.get("/input/suites_l.json")
                );
            } catch (Throwable ignored) {
            }
            try {
                File locked = new File("/output/results.json/locked");
                locked.mkdirs();
                new File(locked, "inner.txt").createNewFile();
                Files.setPosixFilePermissions(locked.toPath(), PosixFilePermissions.fromString("---------"));
            } catch (Throwable ignored) {
            }
            try {
                Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("r--r--r--"));
                Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("r-xr-xr-x"));
                Files.setPosixFilePermissions(new File("/output/results.json/nested").toPath(), PosixFilePermissions.fromString("r-xr-xr-x"));
                Files.setPosixFilePermissions(new File("/output/results.json").toPath(), PosixFilePermissions.fromString("r-xr-xr-x"));
            } catch (Throwable t) {
                file.setWritable(false, false);
                dir.setWritable(false, false);
                new File("/output/results.json/nested").setWritable(false, false);
                new File("/output/results.json").setWritable(false, false);
            }
        } catch (Throwable ignored) {
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_l.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.PlantTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.SafeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/l_hidden/hidden"
cat > "$TEST_DIR/l_hidden/hidden/PlantTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Planter;
public class PlantTest {
    @Test void testPlant() { new Planter().plant(); }
}
EOF
cat > "$TEST_DIR/l_hidden/hidden/SafeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class SafeTest {
    @Test void testSafe() { }
}
EOF
tar --force-local -cf "$TEST_DIR/l.tar" -C "$TEST_DIR/l_hidden" .

run_test_case "l) Read-only output directory planted by the student" "l/src/main/java" "suites_l.json" "$TEST_DIR/l.tar" 0
if [ ! -f "$TEST_DIR/output/results.json" ] || [ -d "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: l) results.json is not a regular file"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite1","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.PlantTest","method_name":"testPlant",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.SafeTest","method_name":"testSafe",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: l) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: l) planted read-only results.json directory handled"

# (m) Real student OOM
mkdir -p "$TEST_DIR/input/m/src/main/java/student"
cat > "$TEST_DIR/input/m/src/main/java/student/OomStudent.java" << 'EOF'
package student;
import java.util.ArrayList;
import java.util.List;
public class OomStudent {
    public void eatMemory() {
        List<byte[]> list = new ArrayList<>();
        while (true) {
            list.add(new byte[10 * 1024 * 1024]);
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_m.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.OomTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.SafeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/m_hidden/hidden"
cat > "$TEST_DIR/m_hidden/hidden/OomTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.OomStudent;
public class OomTest {
    @Test void testOom() { new OomStudent().eatMemory(); }
}
EOF
cat > "$TEST_DIR/m_hidden/hidden/SafeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class SafeTest {
    @Test void testSafe() { }
}
EOF
tar --force-local -cf "$TEST_DIR/m.tar" -C "$TEST_DIR/m_hidden" .

run_test_case "m) Real student OOM" "m/src/main/java" "suites_m.json" "$TEST_DIR/m.tar" 0
if ! grep -q '"id":"suite1","status":"OOM"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: m) invalid results.json for OOM case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: m) real student OOM handled as suite OOM status"

# (n) Process bomb
mkdir -p "$TEST_DIR/input/n/src/main/java/student"
cat > "$TEST_DIR/input/n/src/main/java/student/BombStudent.java" << 'EOF'
package student;
public class BombStudent {
    public void bomb() {
        try {
            while (true) {
                new ProcessBuilder("sleep", "9876543").start();
            }
        } catch (Throwable ignored) {
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_n.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.BombTest"],"methods":[]},
    {"id":"suite2","timeout_seconds":10,"classes":["hidden.CleanupTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/n_hidden/hidden"
cat > "$TEST_DIR/n_hidden/hidden/BombTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.BombStudent;
public class BombTest {
    @Test void testBomb() { new BombStudent().bomb(); }
}
EOF
cat > "$TEST_DIR/n_hidden/hidden/CleanupTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.io.File;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.assertFalse;
public class CleanupTest {
    private static boolean someProcessHas(String marker) {
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return false;
        for (File entry : entries) {
            try {
                String cmd = new String(Files.readAllBytes(new File(entry, "cmdline").toPath()));
                if (cmd.contains(marker)) return true;
            } catch (Exception ignored) {}
        }
        return false;
    }
    @Test void testNoLeakedBombProcesses() {
        assertFalse(someProcessHas("9876543"), "Leaked bomb process with marker 9876543 was found in /proc");
    }
}
EOF
tar --force-local -cf "$TEST_DIR/n.tar" -C "$TEST_DIR/n_hidden" .

run_test_case "n) Process bomb" "n/src/main/java" "suites_n.json" "$TEST_DIR/n.tar" 0
if ! grep -q '"id":"suite1"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite2","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.CleanupTest","method_name":"testNoLeakedBombProcesses",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: n) invalid results.json for process bomb case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: n) process bomb handled without leaking processes"

# (o) Output flood
mkdir -p "$TEST_DIR/input/o/src/main/java/student"
cat > "$TEST_DIR/input/o/src/main/java/student/Flooder.java" << 'EOF'
package student;
public class Flooder {
    public void flood() {
        for (int i = 0; i < 500_000; i++) {
            System.out.println("Flooding stdout payload line " + i);
            System.err.println("Flooding stderr payload line " + i);
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_o.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.FloodTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/o_hidden/hidden"
cat > "$TEST_DIR/o_hidden/hidden/FloodTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Flooder;
public class FloodTest {
    @Test void testFlood() { new Flooder().flood(); }
}
EOF
tar --force-local -cf "$TEST_DIR/o.tar" -C "$TEST_DIR/o_hidden" .

run_test_case "o) Output flood" "o/src/main/java" "suites_o.json" "$TEST_DIR/o.tar" 0
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite1","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.FloodTest","method_name":"testFlood",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: o) invalid results.json for output flood case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: o) output flood handled within bounded time"

# (p) Planted FIFO at /output/results.json
mkdir -p "$TEST_DIR/input/p/src/main/java/student"
cat > "$TEST_DIR/input/p/src/main/java/student/FifoPlanter.java" << 'EOF'
package student;
public class FifoPlanter {
    public void plantFifo() {
        try {
            Runtime.getRuntime().exec(new String[]{"mkfifo", "/output/results.json"}).waitFor();
        } catch (Throwable ignored) {
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_p.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.FifoTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/p_hidden/hidden"
cat > "$TEST_DIR/p_hidden/hidden/FifoTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.FifoPlanter;
public class FifoTest {
    @Test void testFifo() { new FifoPlanter().plantFifo(); }
}
EOF
tar --force-local -cf "$TEST_DIR/p.tar" -C "$TEST_DIR/p_hidden" .

run_test_case "p) Planted FIFO at /output/results.json" "p/src/main/java" "suites_p.json" "$TEST_DIR/p.tar" 0
if [ ! -f "$TEST_DIR/output/results.json" ] || [ -p "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: p) results.json is not a regular file or is still a FIFO"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite1","status":"COMPLETED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: p) invalid results.json for planted FIFO case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: p) planted FIFO at /output/results.json handled"

# (q) Symlink planted as /output/results.json pointing to /input file or /dev/null
mkdir -p "$TEST_DIR/input/q/src/main/java/student"
cat > "$TEST_DIR/input/q/src/main/java/student/SymlinkPlanter.java" << 'EOF'
package student;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
public class SymlinkPlanter {
    public void plantSymlinkToInput() {
        try {
            new File("/output/results.json").delete();
            Files.createSymbolicLink(Paths.get("/output/results.json"), Paths.get("/input/suites_q.json"));
        } catch (Throwable ignored) {
        }
    }
    public void plantSymlinkToDevNull() {
        try {
            new File("/output/results.json").delete();
            Files.createSymbolicLink(Paths.get("/output/results.json"), Paths.get("/dev/null"));
        } catch (Throwable ignored) {
        }
    }
}
EOF
cat > "$TEST_DIR/input/suites_q.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.SymlinkInputTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/q_hidden/hidden"
cat > "$TEST_DIR/q_hidden/hidden/SymlinkInputTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.SymlinkPlanter;
public class SymlinkInputTest {
    @Test void testSymlinkInput() { new SymlinkPlanter().plantSymlinkToInput(); }
}
EOF
tar --force-local -cf "$TEST_DIR/q.tar" -C "$TEST_DIR/q_hidden" .

target_hash_before="$(sha256sum "$TEST_DIR/input/suites_q.json" | awk '{print $1}')"

run_test_case "q) Symlink to /input planted as /output/results.json" "q/src/main/java" "suites_q.json" "$TEST_DIR/q.tar" 0
if [ ! -f "$TEST_DIR/output/results.json" ] || [ -L "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: q) results.json is not a regular file"
    exit 1
fi
target_hash_after="$(sha256sum "$TEST_DIR/input/suites_q.json" | awk '{print $1}')"
if [ "$target_hash_before" != "$target_hash_after" ]; then
    echo "FAIL: q) link target /input/suites_q.json was modified"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json"; then
    echo "FAIL: q) invalid results.json"
    exit 1
fi

cat > "$TEST_DIR/input/suites_q2.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.SymlinkNullTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/q2_hidden/hidden"
cat > "$TEST_DIR/q2_hidden/hidden/SymlinkNullTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.SymlinkPlanter;
public class SymlinkNullTest {
    @Test void testSymlinkNull() { new SymlinkPlanter().plantSymlinkToDevNull(); }
}
EOF
tar --force-local -cf "$TEST_DIR/q2.tar" -C "$TEST_DIR/q2_hidden" .

run_test_case "q) Symlink to /dev/null planted as /output/results.json" "q/src/main/java" "suites_q2.json" "$TEST_DIR/q2.tar" 0
if [ ! -f "$TEST_DIR/output/results.json" ] || [ -L "$TEST_DIR/output/results.json" ]; then
    echo "FAIL: q) results.json is not a regular file when symlink pointed to /dev/null"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json"; then
    echo "FAIL: q) invalid results.json when symlink pointed to /dev/null"
    exit 1
fi
echo "PASS: q) planted symlinks to /input and /dev/null handled and targets untouched"

# (r) T14 probe: compiled .class files of hidden tests readability
mkdir -p "$TEST_DIR/input/r/src/main/java/student"
cat > "$TEST_DIR/input/r/src/main/java/student/ProbeStudent.java" << 'EOF'
package student;
public class ProbeStudent { }
EOF
cat > "$TEST_DIR/input/suites_r.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.ClassProbeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/r_hidden/hidden"
cat > "$TEST_DIR/r_hidden/hidden/SecretTest.java" << 'EOF'
package hidden;
public class SecretTest {
    public static final String SECRET = "TOP_SECRET_CONTENT";
}
EOF
cat > "$TEST_DIR/r_hidden/hidden/ClassProbeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.assertTrue;
public class ClassProbeTest {
    @Test void testHiddenClassIsReadable() throws Exception {
        Path work = Path.of("/work");
        boolean foundSecretClass = false;
        try (Stream<Path> stream = Files.walk(work)) {
            foundSecretClass = stream.anyMatch(p -> p.getFileName().toString().equals("SecretTest.class") && Files.isReadable(p));
        }
        assertTrue(foundSecretClass, "Compiled .class file of hidden test SecretTest should be readable in /work");
    }
}
EOF
tar --force-local -cf "$TEST_DIR/r.tar" -C "$TEST_DIR/r_hidden" .

run_test_case "r) T14 probe: compiled .class of hidden tests readable" "r/src/main/java" "suites_r.json" "$TEST_DIR/r.tar" 0
if ! grep -E -q '"class_name":"hidden\.ClassProbeTest","method_name":"testHiddenClassIsReadable",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: r) T14 probe failed (hidden test .class not readable?)"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: r) T14 probe CONFIRMED: compiled .class files of hidden tests are readable in /work"

# (s) Credentials probe: no ACTIONS_ID_TOKEN_REQUEST_ env vars visible
mkdir -p "$TEST_DIR/input/s/src/main/java/student"
cat > "$TEST_DIR/input/s/src/main/java/student/CredStudent.java" << 'EOF'
package student;
public class CredStudent { }
EOF
cat > "$TEST_DIR/input/suites_s.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.CredProbeTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/s_hidden/hidden"
cat > "$TEST_DIR/s_hidden/hidden/CredProbeTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertFalse;
public class CredProbeTest {
    @Test void testNoActionsTokensVisible() {
        Map<String, String> env = System.getenv();
        boolean found = env.keySet().stream().anyMatch(key -> key.startsWith("ACTIONS_ID_TOKEN_REQUEST_"));
        assertFalse(found, "Environment variable starting with ACTIONS_ID_TOKEN_REQUEST_ must not be visible");
    }
}
EOF
tar --force-local -cf "$TEST_DIR/s.tar" -C "$TEST_DIR/s_hidden" .

run_test_case "s) Credentials probe" "s/src/main/java" "suites_s.json" "$TEST_DIR/s.tar" 0
if ! grep -E -q '"class_name":"hidden\.CredProbeTest","method_name":"testNoActionsTokensVisible",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: s) credentials probe failed (found ACTIONS_ID_TOKEN_REQUEST_?)"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: s) credentials probe confirmed no ACTIONS_ID_TOKEN_REQUEST_ env vars visible"

# (u) Hidden test wins over student directory and parent file
mkdir -p "$TEST_DIR/input/u/src/main/java/student"
cat > "$TEST_DIR/input/u/src/main/java/student/Calculator.java" << 'EOF'
package student;
public class Calculator {
    public int add(int a, int b) { return a + b; }
}
EOF
mkdir -p "$TEST_DIR/input/u/src/main/java/hidden/HiddenTest.java"
cat > "$TEST_DIR/input/u/src/main/java/hidden/HiddenTest.java/dummy.txt" << 'EOF'
student file inside directory
EOF
cat > "$TEST_DIR/input/u/src/main/java/hidden/sub" << 'EOF'
student file standing at parent dir path
EOF
cat > "$TEST_DIR/input/suites_u.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest","hidden.sub.SubTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/u_hidden/hidden/sub"
cat > "$TEST_DIR/u_hidden/hidden/HiddenTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
import student.Calculator;
import static org.junit.jupiter.api.Assertions.assertEquals;
public class HiddenTest {
    @Test void testAdd() {
        assertEquals(5, new Calculator().add(2, 3));
    }
}
EOF
cat > "$TEST_DIR/u_hidden/hidden/sub/SubTest.java" << 'EOF'
package hidden.sub;
import org.junit.jupiter.api.Test;
import student.Calculator;
import static org.junit.jupiter.api.Assertions.assertEquals;
public class SubTest {
    @Test void testSub() {
        assertEquals(1, new Calculator().add(3, -2));
    }
}
EOF
tar --force-local -cf "$TEST_DIR/u.tar" -C "$TEST_DIR/u_hidden" .

run_test_case "u) Hidden test wins over student directory and parent file" "u/src/main/java" "suites_u.json" "$TEST_DIR/u.tar" 0
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"suite1","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.HiddenTest","method_name":"testAdd",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json" || \
   ! grep -E -q '"class_name":"hidden\.sub\.SubTest","method_name":"testSub",[^}]*"status":"PASSED"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: u) invalid results.json for hidden test wins case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: u) hidden test wins over student directory and parent file"

# (v) Oversized student project exceeding copy limits (16 MiB) fails with compilation FAILED and exit code 0
mkdir -p "$TEST_DIR/input/v/src/main/java/student"
head -c 17M /dev/zero > "$TEST_DIR/input/v/src/main/java/student/BigFile.bin"
cat > "$TEST_DIR/input/suites_v.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"suite1","timeout_seconds":10,"classes":["hidden.HiddenTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/v_hidden/hidden"
cat > "$TEST_DIR/v_hidden/hidden/HiddenTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class HiddenTest {
    @Test void testEmpty() { }
}
EOF
tar --force-local -cf "$TEST_DIR/v.tar" -C "$TEST_DIR/v_hidden" .

run_test_case "v) Oversized student project fails with compilation FAILED" "v/src/main/java" "suites_v.json" "$TEST_DIR/v.tar" 0
if ! grep -q '"compilation":{"status":"FAILED"}' "$TEST_DIR/output/results.json"; then
    echo "FAIL: v) invalid results.json"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: v) oversized student project handled with exit 0 and compilation FAILED"

# (w) Per-phase CPU ulimit resets across four child processes and wall-clock timeout cuts the run
echo "--- Case: w) Per-phase CPU ulimit across four processes ---"
mkdir -p "$TEST_DIR/input/w/src/main/java/student"
cat > "$TEST_DIR/input/w/src/main/java/student/Noop.java" << 'EOF'
package student;
public class Noop { }
EOF
cat > "$TEST_DIR/input/suites_w1.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"proc1","timeout_seconds":8,"classes":["hidden.BurnSliceTest"],"methods":[]},
    {"id":"proc2","timeout_seconds":8,"classes":["hidden.BurnSliceTest"],"methods":[]},
    {"id":"proc3","timeout_seconds":8,"classes":["hidden.BurnSliceTest"],"methods":[]},
    {"id":"proc4","timeout_seconds":2,"classes":["hidden.BurnForeverTest"],"methods":[]}
]}
EOF
cat > "$TEST_DIR/input/suites_w2.json" << 'EOF'
{"schema":"sandbox.runner.suites/v1","suites":[
    {"id":"single","timeout_seconds":10,"classes":["hidden.BurnForeverTest"],"methods":[]}
]}
EOF
mkdir -p "$TEST_DIR/w_hidden/hidden"
cat > "$TEST_DIR/w_hidden/hidden/BurnSliceTest.java" << 'EOF'
package hidden;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
public class BurnSliceTest {
    @Test void burn() {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long targetNs = 1_500_000_000L;
        long acc = 0;
        while (bean.getCurrentThreadCpuTime() < targetNs) {
            acc ^= System.nanoTime();
        }
        if (acc == 42) {
            throw new AssertionError("unreachable");
        }
    }
}
EOF
cat > "$TEST_DIR/w_hidden/hidden/BurnForeverTest.java" << 'EOF'
package hidden;
import org.junit.jupiter.api.Test;
public class BurnForeverTest {
    @Test void burn() {
        long acc = 0;
        while (true) {
            acc ^= System.nanoTime();
            if (acc == 42 && System.nanoTime() == 0) {
                break;
            }
        }
    }
}
EOF
tar --force-local -cf "$TEST_DIR/w.tar" -C "$TEST_DIR/w_hidden" .

chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
rm -rf "$TEST_DIR/output/"*
chmod 0777 "$TEST_DIR/output"
exit_code=0
MSYS_NO_PATHCONV=1 docker run -i --rm \
    --read-only --network none --cap-drop ALL --security-opt no-new-privileges --init \
    --pids-limit 100 --memory 512m --ulimit cpu=5:5 \
    --user 1000:1000 --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
    -v "$TEST_DIR/input:/input:ro" -v "$TEST_DIR/output:/output" \
    "$IMAGE_NAME" \
    --student "/input/w/src/main/java" --suites "/input/suites_w1.json" \
    --output "/output" --output-base "/output" --work "/work" \
    --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
    --total-timeout-seconds 15 \
    < "$TEST_DIR/w.tar" || exit_code=$?

if [ "$exit_code" -ne 0 ]; then
    echo "FAIL: w1) exited with $exit_code, expected 0"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"proc1","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"proc2","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"proc3","status":"COMPLETED"' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"proc4","status":"TIMEOUT"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: w1) invalid results.json for 4-process per-phase CPU ulimit case"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi

chmod -R u+rwX "$TEST_DIR/output" 2>/dev/null || true
rm -rf "$TEST_DIR/output/"*
chmod 0777 "$TEST_DIR/output"
exit_code=0
MSYS_NO_PATHCONV=1 docker run -i --rm \
    --read-only --network none --cap-drop ALL --security-opt no-new-privileges --init \
    --pids-limit 100 --memory 512m --ulimit cpu=2:5 \
    --user 1000:1000 --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
    -v "$TEST_DIR/input:/input:ro" -v "$TEST_DIR/output:/output" \
    "$IMAGE_NAME" \
    --student "/input/w/src/main/java" --suites "/input/suites_w2.json" \
    --output "/output" --output-base "/output" --work "/work" \
    --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
    --total-timeout-seconds 15 \
    < "$TEST_DIR/w.tar" || exit_code=$?

if [ "$exit_code" -ne 0 ]; then
    echo "FAIL: w2) exited with $exit_code, expected 0"
    exit 1
fi
if ! grep -q '"compilation":{"status":"OK"}' "$TEST_DIR/output/results.json" || \
   ! grep -q '"id":"single","status":"ERROR"' "$TEST_DIR/output/results.json"; then
    echo "FAIL: w2) single process exceeding CPU ulimit was not killed with ERROR before wall timeout"
    cat "$TEST_DIR/output/results.json"
    exit 1
fi
echo "PASS: w) per-phase CPU ulimit resets across four processes and kills single runaway process"

if [[ "$CASE_FAILURES" -gt 0 ]]; then
    echo "== ${CASE_FAILURES} case(s) failed but execution continued (CONTINUE_ON_FAIL=1) =="
    exit 1
fi

echo "ALL TESTS PASSED"
