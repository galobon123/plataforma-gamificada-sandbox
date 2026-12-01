package ar.edu.utn.frc.tup.p4.security.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BearerHeaderTest {

    @Test
    void extractsTheTokenWhateverTheCaseOfTheScheme() {
        assertThat(BearerHeader.tokenOf("Bearer abc.def.ghi")).isEqualTo("abc.def.ghi");
        assertThat(BearerHeader.tokenOf("bearer abc.def.ghi")).isEqualTo("abc.def.ghi");
        assertThat(BearerHeader.tokenOf("BEARER   abc.def.ghi  ")).isEqualTo("abc.def.ghi");
    }

    @Test
    void isNullWhenTheHeaderIsNotABearerOne() {
        assertThat(BearerHeader.tokenOf(null)).isNull();
        assertThat(BearerHeader.tokenOf("abc.def.ghi")).isNull();
        assertThat(BearerHeader.tokenOf("Basic dXNlcjpwYXNz")).isNull();
        assertThat(BearerHeader.tokenOf("Bearerabc")).isNull();
    }

    @Test
    void isEmptyWhenThereIsNoTokenAfterTheScheme() {
        assertThat(BearerHeader.tokenOf("Bearer   ")).isEmpty();
    }
}
