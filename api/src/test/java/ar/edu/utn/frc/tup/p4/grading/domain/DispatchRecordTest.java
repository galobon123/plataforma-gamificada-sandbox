package ar.edu.utn.frc.tup.p4.grading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DispatchRecordTest {

    @Test
    void defensiveCopiesPreventExternalModification() {
        final byte[] source = new byte[] {1, 2, 3};
        final byte[] tests = new byte[] {4, 5, 6};

        final DispatchRecord record = new DispatchRecord(source, tests, "{}", 10L, "run-1");

        // Mutate original arrays
        source[0] = 99;
        tests[0] = 99;

        assertThat(record.sourceTarball()).containsExactly((byte) 1, (byte) 2, (byte) 3);
        assertThat(record.testsTarball()).containsExactly((byte) 4, (byte) 5, (byte) 6);

        // Mutate returned array
        record.sourceTarball()[0] = 99;
        assertThat(record.sourceTarball()).containsExactly((byte) 1, (byte) 2, (byte) 3);
    }

    @Test
    void equalsAndHashCodeRelyOnArrayContents() {
        final DispatchRecord record1 = new DispatchRecord(new byte[] {1, 2}, new byte[] {3}, "{}", 1L, "run");
        final DispatchRecord record2 = new DispatchRecord(new byte[] {1, 2}, new byte[] {3}, "{}", 1L, "run");
        final DispatchRecord record3 = new DispatchRecord(new byte[] {9}, new byte[] {3}, "{}", 1L, "run");

        assertThat(record1).isEqualTo(record2);
        assertThat(record1.hashCode()).isEqualTo(record2.hashCode());
        assertThat(record1).isNotEqualTo(record3);
    }

    @Test
    void handlesNullArrays() {
        final DispatchRecord record = new DispatchRecord(null, null, null, 0L, null);
        assertThat(record.sourceTarball()).isNull();
        assertThat(record.testsTarball()).isNull();
        assertThat(record).isEqualTo(new DispatchRecord(null, null, null, 0L, null));
    }
}
