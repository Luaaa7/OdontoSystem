package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Telemetría de la web: qué se guarda, qué se limpia y qué se rechaza. */
class TelemetriaWebServiceTest {

    private static final String CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TelemetriaWebService servicio = new TelemetriaWebService(jdbc);

    @Test
    @DisplayName("Guarda las mediciones redondeadas, con la ruta sin id ni consulta y el navegador del User-Agent")
    void guardaVitals() {
        servicio.registrar("""
                {"tipo":"vitals","ruta":"/paciente/dentista/3f2b8c1e-9a4d-4e5f-8b6a-1c2d3e4f5a6b?x=1#top",
                 "lcp_ms":1834.6,"inp_ms":96,"cls":0.04217}""", CHROME);

        verify(jdbc).update(TelemetriaWebService.SQL_VITALS, "/paciente/dentista/:id", 1835, 96, 0.042, "Chrome");
    }

    @Test
    @DisplayName("Una medición fuera de rango se descarta; si no queda ninguna, 400")
    void vitalsFueraDeRango() {
        servicio.registrar("{\"tipo\":\"vitals\",\"ruta\":\"/\",\"lcp_ms\":999999,\"cls\":0.1}", null);
        verify(jdbc).update(TelemetriaWebService.SQL_VITALS, "/", null, null, 0.1, "Desconocido");

        assertThatThrownBy(() -> servicio.registrar("{\"tipo\":\"vitals\",\"ruta\":\"/\",\"lcp_ms\":-1,\"inp_ms\":\"x\"}", CHROME))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    @DisplayName("Un error se guarda sin correos, números largos ni URL")
    void guardaError() {
        servicio.registrar("""
                {"tipo":"error","ruta":"/paciente/agendar/12",
                 "mensaje":"TypeError: fallo para ana@gmail.com\\n en https://api.x.pe/t?token=abc DNI 12345678"}""",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36");

        verify(jdbc).update(TelemetriaWebService.SQL_ERROR,
                "TypeError: fallo para [correo] en [url] DNI [número]", "/paciente/agendar/:id", "Chrome Android");
    }

    @Test
    @DisplayName("La app registra su versión con su id al azar (un celular = una fila)")
    void guardaVersionApp() {
        servicio.registrar("{\"tipo\":\"app\",\"version\":\"1.6\",\"dispositivo\":\"3F2B8C1E-9A4D-4E5F-8B6A-1C2D3E4F5A6B\"}",
                CHROME);

        verify(jdbc).update(TelemetriaWebService.SQL_APP, "3f2b8c1e-9a4d-4e5f-8b6a-1c2d3e4f5a6b", "1.6");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"tipo\":\"app\",\"version\":\"1.6\"}",
            "{\"tipo\":\"app\",\"version\":\"uno\",\"dispositivo\":\"3f2b8c1e-9a4d-4e5f-8b6a-1c2d3e4f5a6b\"}",
            "{\"tipo\":\"app\",\"version\":\"1.6\",\"dispositivo\":\"ana@gmail.com\"}"})
    @DisplayName("Rechaza una versión o un id que no tienen el formato esperado")
    void rechazaVersionApp(String cuerpo) {
        assertThatThrownBy(() -> servicio.registrar(cuerpo, CHROME)).isInstanceOf(ResponseStatusException.class);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("Los errores de la app se guardan como «App Android» para separarlos de los de la web")
    void errorDeLaApp() {
        servicio.registrar("{\"tipo\":\"error\",\"canal\":\"app\",\"ruta\":\"/misCitas\",\"mensaje\":\"TypeError: x\"}",
                "Mozilla/5.0 (Linux; Android 14; wv) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36");

        verify(jdbc).update(TelemetriaWebService.SQL_ERROR, "TypeError: x", "/misCitas", "App Android");
    }

    @Test
    @DisplayName("Los errores de la app en iPhone se guardan como «App iPhone»")
    void errorDeLaAppIphone() {
        servicio.registrar("{\"tipo\":\"error\",\"canal\":\"app\",\"ruta\":\"/inicio\",\"mensaje\":\"TypeError: y\"}",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148");

        verify(jdbc).update(TelemetriaWebService.SQL_ERROR, "TypeError: y", "/inicio", "App iPhone");
    }

    @Test
    @DisplayName("Un error de la app sin User-Agent se guarda como «App Android»")
    void errorDeLaAppSinUserAgent() {
        servicio.registrar("{\"tipo\":\"error\",\"canal\":\"app\",\"ruta\":\"/inicio\",\"mensaje\":\"TypeError: z\"}", null);

        verify(jdbc).update(TelemetriaWebService.SQL_ERROR, "TypeError: z", "/inicio", "App Android");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "no es json", "[1,2]", "{\"tipo\":\"otro\"}", "{\"tipo\":\"error\",\"mensaje\":\"  \"}"})
    @DisplayName("Rechaza con 400 lo que no es un evento válido")
    void rechaza(String cuerpo) {
        assertThatThrownBy(() -> servicio.registrar(cuerpo, CHROME)).isInstanceOf(ResponseStatusException.class);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("Rechaza un cuerpo demasiado grande sin leerlo")
    void muyGrande() {
        String grande = "{\"tipo\":\"error\",\"mensaje\":\"" + "x".repeat(TelemetriaWebService.MAX_CUERPO) + "\"}";
        assertThatThrownBy(() -> servicio.registrar(grande, CHROME)).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "/, /",
            "'', /otra",
            "https://evil.pe/x, /otra",
            "/paciente/catalogo/, /paciente/catalogo",
            "/dentist/historial/abcdefghijklmnopqrstuvwxyz0123456789, /dentist/historial/:id",
            "/a<script>, /otra",
            "/x?y=1, /x",
    })
    @DisplayName("Reduce la ruta a su parte fija")
    void rutas(String entrada, String esperada) {
        assertThat(TelemetriaWebService.ruta(entrada)).isEqualTo(esperada);
    }

    @Test
    @DisplayName("Un mensaje largo se corta a 300 caracteres")
    void mensajeLargo() {
        assertThat(TelemetriaWebService.mensaje("a".repeat(500))).hasSize(TelemetriaWebService.MAX_MENSAJE);
    }

    @ParameterizedTest
    @CsvSource({
            "Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 Chrome/131.0 Safari/537.36 Edg/131.0, Edge",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1, Safari iPhone",
            "Mozilla/5.0 (Android 14; Mobile; rv:132.0) Gecko/132.0 Firefox/132.0, Firefox Android",
            "Mozilla/5.0 (Linux; Android 14) SamsungBrowser/26.0 Chrome/122.0 Mobile Safari/537.36, Samsung Internet Android",
            "Mozilla/5.0 (Windows NT 10.0) Chrome/131.0 Safari/537.36 OPR/114.0, Opera",
            "curl/8.0, Otro",
            "'  ', Desconocido",
    })
    @DisplayName("Deduce el navegador del User-Agent")
    void navegadores(String ua, String esperado) {
        assertThat(TelemetriaWebService.navegador(ua)).isEqualTo(esperado);
    }

    @Test
    @DisplayName("La limpieza diaria borra lo de más de 30 días en las dos tablas")
    void limpiar() {
        servicio.limpiar();
        verify(jdbc).update(TelemetriaWebService.SQL_LIMPIAR_VITALS);
        verify(jdbc).update(TelemetriaWebService.SQL_LIMPIAR_ERRORES);
        verify(jdbc).update(TelemetriaWebService.SQL_LIMPIAR_APP);
    }
}
