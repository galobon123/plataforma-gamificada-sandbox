#!/usr/bin/env bash
set -euo pipefail

# Test script for ArchUnit in java21-junit image
# Builds the image, runs a test container with a minimal ArchUnit test class,
# verifies both passing and failing rules are reported by JUnit Platform,
# and checks /libs permissions.

IMAGE_NAME="java21-junit:test-archunit"
DOCKERFILE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Optional mutex directory (mkdir/rmdir) for machines where several builds must not run at once.
LOCK_DIR="${DOCKER_BUILD_LOCK_DIR:-}"

echo "=== ArchUnit test for java21-junit image ==="

if [ -n "$LOCK_DIR" ]; then
    echo "Acquiring docker build mutex..."
    while ! mkdir "$LOCK_DIR" 2>/dev/null; do
        sleep 5
    done
fi

cleanup() {
    docker rmi "$IMAGE_NAME" > /dev/null 2>&1 || true
    if [ -n "$LOCK_DIR" ]; then rmdir "$LOCK_DIR" 2>/dev/null || true; fi
    if [ -n "${CTX:-}" ]; then rm -rf "$CTX"; fi
}
trap cleanup EXIT

# Build the image
# Context is images/ (parent of java21-junit/); -f points to the per-image Dockerfile.
# Use a staged LF-only copy sent via stdin (tar stream) to avoid Windows path issues with Docker.
echo "Building image $IMAGE_NAME from images/ context..."
IMAGES_DIR="$(cd "$DOCKERFILE_DIR/.." && pwd)"
CTX=$(mktemp -d)
mkdir -p "$CTX/common" "$CTX/java21-junit"
tr -d '\r' < "$IMAGES_DIR/common/supervisor.sh" > "$CTX/common/supervisor.sh"
tr -d '\r' < "$DOCKERFILE_DIR/Dockerfile" > "$CTX/java21-junit/Dockerfile"
tr -d '\r' < "$IMAGES_DIR/.dockerignore" > "$CTX/.dockerignore"
tar -cf - -C "$CTX" . | docker build -t "$IMAGE_NAME" -f java21-junit/Dockerfile -

# Get image size
echo "Image size after build:"
docker image ls "$IMAGE_NAME" --format "{{.Size}}"

# Run the test inside the hardened container
echo "Running ArchUnit test inside container..."
if docker run --rm --entrypoint bash \
    --read-only \
    --network none \
    --cap-drop ALL \
    --security-opt no-new-privileges \
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
    -u 1000:1000 \
    "$IMAGE_NAME" -c '
set -euo pipefail

echo "=== Inside container: checking /libs permissions ==="
ls -la /libs/
echo "---"
stat -c "%a %U:%G %n" /libs
stat -c "%a %U:%G %n" /libs/*.jar

# Verify /libs is root:root 0755
if [ "$(stat -c "%a %U:%G" /libs)" != "755 root:root" ]; then
    echo "FAIL: /libs permissions are not 0755 root:root"
    exit 1
fi

# Verify all jars are 0444 root:root
for jar in /libs/*.jar; do
    if [ "$(stat -c "%a %U:%G" "$jar")" != "444 root:root" ]; then
        echo "FAIL: $jar permissions are not 0444 root:root"
        exit 1
    fi
done

echo "PASS: /libs permissions verified"

# Verify uid 1000 cannot write to /libs
echo "=== Checking uid 1000 cannot write to /libs ==="
if touch /libs/test_write 2>/dev/null; then
    echo "FAIL: uid 1000 can write to /libs"
    rm -f /libs/test_write
    exit 1
else
    echo "PASS: uid 1000 cannot write to /libs"
fi

# Create test class
echo "=== Creating ArchitectureTest.java ==="
cd /work
cat > ArchitectureTest.java << "ENDOFFILE"
package test;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;

@AnalyzeClasses(packages = "test")
public class ArchitectureTest {

    @ArchTest
    static final ArchRule passing_rule = ArchRuleDefinition.classes()
        .that().haveSimpleName("ArchitectureTest")
        .should().haveSimpleName("ArchitectureTest")
        .because("a class should have its own name");

    @ArchTest
    static final ArchRule failing_rule = ArchRuleDefinition.classes()
        .that().haveSimpleName("ArchitectureTest")
        .should().haveSimpleName("NonExistentName")
        .because("this rule is designed to fail");
}
ENDOFFILE
mkdir -p test
mv ArchitectureTest.java test/

# Compile the test class
echo "=== Compiling ArchitectureTest.java ==="
javac -cp "/libs/*" test/ArchitectureTest.java

# Run with JUnit Platform Console Launcher
echo "=== Running ArchUnit tests via JUnit Platform ==="
java -cp "/libs/*:/work" org.junit.platform.console.ConsoleLauncher execute --select-class test.ArchitectureTest 2>&1 | tee /work/test-output.txt || true

# Check test results
echo "=== Analyzing test results ==="
if grep -q "FAILED\|✘" /work/test-output.txt; then
    echo "PASS: JUnit reported at least one FAILED test (the deliberately violated rule)"
else
    echo "FAIL: No FAILED test reported by JUnit Platform"
    exit 1
fi

if grep -q "PASSED\|✔" /work/test-output.txt; then
    echo "PASS: JUnit reported at least one PASSED test"
else
    echo "FAIL: No PASSED test reported by JUnit Platform"
    exit 1
fi

# Verify both specific rules executed
if grep -q "passing_rule" /work/test-output.txt && grep -q "failing_rule" /work/test-output.txt; then
    echo "PASS: Both passing_rule and failing_rule were executed"
else
    echo "FAIL: Not both rules were executed"
    exit 1
fi

# The output of the tests is returned raw to the student: the library must not add warnings of its own
if grep -q "SLF4J" /work/test-output.txt; then
    echo "FAIL: SLF4J printed a warning (no logging provider in /libs)"
    exit 1
fi
echo "PASS: no SLF4J warning in the output"

echo "=== All checks passed ==="
'; then
    echo ""
    echo "=== RESULT: PASS ==="
    exit 0
else
    echo ""
    echo "=== RESULT: FAIL ==="
    exit 1
fi