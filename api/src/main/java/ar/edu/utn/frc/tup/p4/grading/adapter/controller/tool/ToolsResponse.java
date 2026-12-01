package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import ar.edu.utn.frc.tup.p4.grading.domain.tool.PredefinedTool;

import java.util.List;

/**
 * Wire response for the tools catalog list endpoint (HU-12.3-T4).
 *
 * @param tools the list of predefined tools
 */
public record ToolsResponse(List<ToolResponse> tools) {

    /**
     * Maps a list of domain tools to the wire response.
     *
     * @param tools domain tools
     * @return wire response
     */
    public static ToolsResponse from(final List<PredefinedTool> tools) {
        return new ToolsResponse(tools.stream().map(ToolResponse::from).toList());
    }
}
