package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import org.junit.jupiter.api.Test;

/** Pins the facts each supervised runtime exposes through its public accessors. */
class SupervisedJobRuntimeKindTest {

    private static final long MIB = 1024L * 1024;

    @Test
    void vitestKeepsItsValues() {
        RuntimeKind kind = RuntimeKind.VITEST;
        assertThat(kind.label()).isEqualTo("Vitest");
        assertThat(kind.imageFolder()).isEqualTo("node22-vitest");
        assertThat(kind.runnerScript()).isEqualTo("/supervised/node22-vitest/runner.sh");
        assertThat(kind.reportName()).isEqualTo("junit.xml");
        assertThat(kind.fileBytes()).isEqualTo(33_554_432L);
        assertThat(kind.workMb()).isEqualTo(64L);
        assertThat(kind.cpuSeconds()).isEqualTo(20L);
        assertThat(kind.testLanguage()).isEqualTo(TestLanguage.JAVASCRIPT);
        assertThat(kind.budgetVariable()).isNull();
        assertThat(kind.maxBudgetSeconds()).isZero();
    }

    @Test
    void dotnetKeepsItsValues() {
        RuntimeKind kind = RuntimeKind.DOTNET;
        assertThat(kind.label()).isEqualTo(".NET");
        assertThat(kind.imageFolder()).isEqualTo("dotnet10-mstest");
        assertThat(kind.runnerScript()).isEqualTo("/supervised/dotnet10-mstest/runner.sh");
        assertThat(kind.reportName()).isEqualTo("results.trx");
        assertThat(kind.fileBytes()).isEqualTo(64 * MIB);
        assertThat(kind.workMb()).isEqualTo(64L);
        assertThat(kind.cpuSeconds()).isEqualTo(20L);
        assertThat(kind.testLanguage()).isEqualTo(TestLanguage.CSHARP);
        assertThat(kind.budgetVariable()).isEqualTo("SANDBOX_DOTNET_SECONDS");
        assertThat(kind.maxBudgetSeconds()).isEqualTo(50);
    }

    @Test
    void dotnetWebKeepsItsValues() {
        RuntimeKind kind = RuntimeKind.DOTNET_WEB;
        assertThat(kind.label()).isEqualTo(".NET (service)");
        assertThat(kind.imageFolder()).isEqualTo("dotnet10-mstest");
        assertThat(kind.runnerScript()).isEqualTo("/supervised/dotnet10-mstest/runner-web.sh");
        assertThat(kind.reportName()).isEqualTo("results.trx");
        assertThat(kind.fileBytes()).isEqualTo(64 * MIB);
        assertThat(kind.workMb()).isEqualTo(160L);
        assertThat(kind.cpuSeconds()).isEqualTo(20L);
        assertThat(kind.testLanguage()).isEqualTo(TestLanguage.CSHARP);
        assertThat(kind.budgetVariable()).isEqualTo("SANDBOX_DOTNET_SECONDS");
        assertThat(kind.maxBudgetSeconds()).isEqualTo(50);
    }

    @Test
    void springKeepsItsValues() {
        RuntimeKind kind = RuntimeKind.SPRING;
        assertThat(kind.label()).isEqualTo("Spring Boot");
        assertThat(kind.imageFolder()).isEqualTo("java21-spring");
        assertThat(kind.runnerScript()).isEqualTo("/supervised/java21-spring/runner.sh");
        assertThat(kind.reportName()).isEqualTo("junit.xml");
        assertThat(kind.fileBytes()).isEqualTo(64 * MIB);
        assertThat(kind.workMb()).isEqualTo(64L);
        assertThat(kind.cpuSeconds()).isEqualTo(50L);
        assertThat(kind.testLanguage()).isEqualTo(TestLanguage.JAVA);
        assertThat(kind.budgetVariable()).isEqualTo("SANDBOX_JAVA_SECONDS");
        assertThat(kind.maxBudgetSeconds()).isEqualTo(50);
    }
}
