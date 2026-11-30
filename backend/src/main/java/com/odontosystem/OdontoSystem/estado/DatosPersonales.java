package com.odontosystem.OdontoSystem.estado;

import java.util.regex.Pattern;

/**
 * Quita correos y números largos (DNI, celulares, tarjetas) de un texto antes de guardarlo o mostrarlo en el panel.
 * <p>
 * Los correos se buscan recorriendo el texto una sola vez, sin expresión regular: una regex del tipo
 * {@code [^\s]+@\S+} se vuelve a probar desde cada posición y con textos largos sin «@» tarda mucho (Sonar S8786).
 */
public final class DatosPersonales {

    static final String CORREO = "[correo]";
    static final String NUMERO = "[número]";

    /** 6 o más dígitos, que pueden venir separados por un espacio o un guion (987 654 321, 987-654-321). */
    private static final Pattern NUMERO_LARGO = Pattern.compile("\\d(?:[\\s-]?+\\d){5,}+");

    private DatosPersonales() {
    }

    /** El texto sin correos ni números de 6 o más dígitos. */
    public static String ocultar(String texto) {
        if (texto == null || texto.isEmpty()) {
            return texto;
        }
        return NUMERO_LARGO.matcher(sinCorreos(texto)).replaceAll(NUMERO);
    }

    /** Cambia cada «algo@algo» por [correo]. Lo que rodea al correo (espacios, &lt; &gt;, comillas…) se conserva. */
    static String sinCorreos(String texto) {
        int n = texto.length();
        StringBuilder salida = new StringBuilder(n);
        int copiado = 0;
        int desde = 0;
        while (desde < n) {
            int arroba = texto.indexOf('@', desde);
            if (arroba < 0) {
                break;
            }
            int inicio = arroba;
            while (inicio > copiado && !esBorde(texto.charAt(inicio - 1)) && texto.charAt(inicio - 1) != '@') {
                inicio--;
            }
            if (inicio == arroba) {
                // Sin nada antes de la @ no es un correo; no se mira lo de después para no recorrerlo otra vez
                desde = arroba + 1;
                continue;
            }
            int fin = arroba + 1;
            while (fin < n && !esBorde(texto.charAt(fin))) {
                fin++;
            }
            if (fin > arroba + 1) {
                salida.append(texto, copiado, inicio).append(CORREO);
                copiado = fin;
                desde = fin;
            } else {
                desde = arroba + 1;
            }
        }
        return salida.append(texto, copiado, n).toString();
    }

    private static boolean esBorde(char c) {
        return Character.isWhitespace(c) || c == '<' || c == '>' || c == '(' || c == ')' || c == '"' || c == '\''
                || c == ',' || c == ';';
    }
}
