package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

/**
 * The output of the runner for one execution, evidence for the teacher only (issue #569).
 * @param stdout standard output, maybe cut at the start by the agent
 * @param stderr standard error, maybe cut at the start by the agent
 * @param truncated whether the agent cut any stream to fit its cap
 */
public record ExecutionEvidenceResponse(String stdout, String stderr, boolean truncated) {
}
