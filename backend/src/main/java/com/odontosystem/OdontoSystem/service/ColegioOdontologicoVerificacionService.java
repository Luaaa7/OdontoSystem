package com.odontosystem.OdontoSystem.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
public class ColegioOdontologicoVerificacionService {

    private static final String URL_BUSCADOR = "https://siga.ccdp.org.pe/consultas_web/consulta_colegiado.asp";

    public ResultadoVerificacionCop verificar(String numeroColegiatura) {
        long inicio = System.nanoTime();
        try {
            Document doc = Jsoup.connect(URL_BUSCADOR)
                    .data("TxtBusqueda", numeroColegiatura)
                    .timeout(10_000)
                    .userAgent("Mozilla/5.0 (compatible; OdontoSystemVerificador/1.0)")
                    .post();

            return leerResultado(doc, numeroColegiatura).conDuracion(milisDesde(inicio));

        } catch (IOException e) {
            return new ResultadoVerificacionCop(EstadoVerificacionCop.ERROR_VERIFICACION, null, null, milisDesde(inicio));
        }
    }

    private static long milisDesde(long inicioNanos) {
        return (System.nanoTime() - inicioNanos) / 1_000_000;
    }

    /**
     * Lee la tabla de resultados del buscador del COP (separado de la conexión para poder probarlo sin internet).
     */
    static ResultadoVerificacionCop leerResultado(Document doc, String numeroColegiatura) {
        if (doc.select("table.lista").isEmpty()) {
            // Sin tabla puede ser "no hay resultados" o que el COP cambió su página. Si no dice que no encontró nada,
            // se trata como cambio de página: el perfil queda pendiente y se reintenta, en vez de rechazar a un
            // odontólogo válido por un problema del scraper.
            String texto = doc.text().toLowerCase(java.util.Locale.ROOT);
            return new ResultadoVerificacionCop(texto.contains("no se encontr") || texto.contains("no existe")
                    ? EstadoVerificacionCop.NO_ENCONTRADO : EstadoVerificacionCop.PAGINA_CAMBIO, null, null);
        }
        Elements filas = doc.select("table.lista tr");

        for (Element fila : filas) {
            Elements celdas = fila.select("td");
            if (celdas.size() < 4) {
                continue; // fila de encabezado o fila oculta de paginación
            }

            String copEncontrado = celdas.get(0).text().trim();
            if (!mismoNumero(copEncontrado, numeroColegiatura)) {
                continue;
            }

            String nombre = celdas.get(2).text().trim();
            String region = celdas.get(3).text().trim();

            return new ResultadoVerificacionCop(EstadoVerificacionCop.VERIFICADO_IDENTIDAD, nombre, region);
        }

        return new ResultadoVerificacionCop(EstadoVerificacionCop.NO_ENCONTRADO, null, null);
    }

    /**
     * El buscador muestra el COP con ceros a la izquierda (el 1000 aparece como "01000"), así que se comparan
     * solo los dígitos y sin esos ceros.
     */
    static boolean mismoNumero(String encontrado, String buscado) {
        String a = soloDigitos(encontrado);
        String b = soloDigitos(buscado);
        return !a.isEmpty() && a.equals(b);
    }

    private static String soloDigitos(String texto) {
        if (texto == null) return "";
        return texto.replaceAll("\\D", "").replaceFirst("^0+(?=\\d)", "");
    }

    public enum EstadoVerificacionCop {
        VERIFICADO_IDENTIDAD,
        NO_ENCONTRADO,
        ERROR_VERIFICACION,
        /** La página respondió pero ya no tiene la tabla de resultados: el COP cambió su buscador. */
        PAGINA_CAMBIO
    }

    /** {@code duracionMs}: cuánto tardó la consulta (null si no se midió). */
    public record ResultadoVerificacionCop(EstadoVerificacionCop estado, String nombreEncontrado, String region,
                                           Long duracionMs) {

        public ResultadoVerificacionCop(EstadoVerificacionCop estado, String nombreEncontrado, String region) {
            this(estado, nombreEncontrado, region, null);
        }

        ResultadoVerificacionCop conDuracion(long ms) {
            return new ResultadoVerificacionCop(estado, nombreEncontrado, region, ms);
        }
    }
}
