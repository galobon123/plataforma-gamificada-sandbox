package ar.edu.utn.frc.tup.p4.runner.cycle.slicea;

import ar.edu.utn.frc.tup.p4.runner.cycle.sliceb.SliceB;

/**
 * Test fixture node in slice A forming a cycle with slice B.
 */
public class SliceA {
    @SuppressWarnings("unused")
    private SliceB dependencyB;
}
