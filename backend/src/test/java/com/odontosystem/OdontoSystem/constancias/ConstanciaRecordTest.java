package com.odontosystem.OdontoSystem.constancias;

import com.odontosystem.OdontoSystem.constancias.ConstanciaService.Constancia;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** La constancia compara el contenido del PDF, no la referencia del arreglo. */
class ConstanciaRecordTest {

    @Test
    @DisplayName("Dos constancias con el mismo nombre y los mismos bytes son iguales")
    void igualdadPorContenido() {
        Constancia a = new Constancia("constancia-1.pdf", new byte[] {1, 2, 3});
        Constancia b = new Constancia("constancia-1.pdf", new byte[] {1, 2, 3});

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new Constancia("constancia-1.pdf", new byte[] {9}));
        assertThat(a).isNotEqualTo(new Constancia("otra.pdf", new byte[] {1, 2, 3}));
        Object otroTipo = new Object();
        assertThat(a).isNotEqualTo(otroTipo);
        assertThat(a.toString()).isEqualTo("Constancia[constancia-1.pdf, 3 bytes]");
        assertThat(new Constancia(null, null).toString()).isEqualTo("Constancia[null, 0 bytes]");
        assertThat(new Constancia(null, null)).isEqualTo(new Constancia(null, null));
    }
}
