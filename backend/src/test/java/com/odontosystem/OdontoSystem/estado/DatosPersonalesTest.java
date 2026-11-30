package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** Correos y números largos fuera de los textos que ve el panel. */
class DatosPersonalesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "escríbanme a ana.p@gmail.com | escríbanme a [correo]",
            "550 buzón <lucia@correo.pe> lleno | 550 buzón <[correo]> lleno",
            "de (a@b.pe), y c@d.pe; listo | de ([correo]), y [correo]; listo",
            "mi cel 987 654 321 | mi cel [número]",
            "dni 12345678 y ruc 20-123456789 | dni [número] y ruc [número]",
            "a las 10 con @juan y correo@ | a las 10 con @juan y correo@",
            "a@@b | [correo]",
    })
    @DisplayName("Tapa correos y números de 6 o más dígitos, y deja lo demás")
    void ocultar(String texto, String esperado) {
        assertThat(DatosPersonales.ocultar(texto)).isEqualTo(esperado);
    }

    @Test
    @DisplayName("Texto vacío o nulo queda igual")
    void vacio() {
        assertThat(DatosPersonales.ocultar(null)).isNull();
        assertThat(DatosPersonales.ocultar("")).isEmpty();
    }

    @Test
    @DisplayName("Un texto enorme sin correos ni números se procesa al instante (sin retroceso)")
    void rapido() {
        String largo = "a".repeat(200_000) + "@" + " ".repeat(200_000) + "@".repeat(50_000);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> DatosPersonales.ocultar(largo));
    }
}
