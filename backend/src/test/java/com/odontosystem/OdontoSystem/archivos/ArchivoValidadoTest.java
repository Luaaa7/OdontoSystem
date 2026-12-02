package com.odontosystem.OdontoSystem.archivos;

import com.odontosystem.OdontoSystem.archivos.ArchivoService.ArchivoValidado;
import com.odontosystem.OdontoSystem.archivos.ArchivoService.Formato;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** El archivo validado compara sus bytes, no la referencia del arreglo. */
class ArchivoValidadoTest {

    @Test
    @DisplayName("Mismo formato y mismos bytes: iguales; cambia cualquiera de los dos: distintos")
    void igualdadPorContenido() {
        Formato formato = Formato.values()[0];
        ArchivoValidado a = new ArchivoValidado(new byte[] {1, 2}, formato);
        ArchivoValidado b = new ArchivoValidado(new byte[] {1, 2}, formato);

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new ArchivoValidado(new byte[] {3}, formato));
        Object otroTipo = new Object();
        assertThat(a).isNotEqualTo(otroTipo);
        assertThat(a.toString()).isEqualTo("ArchivoValidado[" + formato + ", 2 bytes]");
        ArchivoValidado vacio = new ArchivoValidado(null, null);
        assertThat(vacio.toString()).isEqualTo("ArchivoValidado[null, 0 bytes]");
        assertThat(vacio.hashCode()).isEqualTo(new ArchivoValidado(null, null).hashCode());
    }
}
