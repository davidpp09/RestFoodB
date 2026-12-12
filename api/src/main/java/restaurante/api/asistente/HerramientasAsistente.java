package restaurante.api.asistente;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * La lista CERRADA de herramientas que el modelo puede usar, y sus instrucciones.
 *
 * Los esquemas van en modo estricto: el modelo no puede inventar parámetros ni
 * mandar tipos equivocados. Aun así, el backend vuelve a validar todo lo que
 * llega (ver {@link AsistenteService}): el esquema estricto es la primera
 * barrera, no la única.
 */
public final class HerramientasAsistente {

    private HerramientasAsistente() {}

    public static final String CONSULTAR = "consultar_precios";
    public static final String PROPONER = "proponer_cambio_precios";
    public static final String SALDO = "consultar_saldo";

    public record Definicion(String nombre, String descripcion, Map<String, Object> propiedades) {}

    private static Map<String, Object> textoONulo(String descripcion) {
        return Map.of("type", List.of("string", "null"), "description", descripcion);
    }

    private static Map<String, Object> numeroONulo(String descripcion) {
        return Map.of("type", List.of("number", "null"), "description", descripcion);
    }

    private static Map<String, Object> opciones(String descripcion, String... valores) {
        return Map.of("type", "string", "enum", List.of(valores), "description", descripcion);
    }

    private static Map<String, Object> ordenadas(Object... pares) {
        var mapa = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pares.length; i += 2) mapa.put((String) pares[i], pares[i + 1]);
        return mapa;
    }

    public static final List<Definicion> TODAS = List.of(
            new Definicion(CONSULTAR,
                    "Busca platillos de la carta y muestra sus precios. Úsala para cualquier pregunta "
                            + "sobre precios (\"¿cuánto cuesta el pozole?\", \"¿qué cuesta 70?\"). Tú no "
                            + "conoces los precios: el sistema los muestra.",
                    ordenadas(
                            "nombre", textoONulo("Nombre o parte del nombre del platillo, como lo dijo el usuario. Nulo si no lo mencionó."),
                            "categoria", textoONulo("Categoría exacta de la lista, si la mencionó. Nulo si no."),
                            "precio", numeroONulo("Precio actual por el que filtrar, en pesos. Nulo si no lo mencionó."),
                            "campo", opciones("Qué precio: COMIDA, DESAYUNO, o AMBOS si no lo especificó.",
                                    "COMIDA", "DESAYUNO", "AMBOS"))),
            new Definicion(PROPONER,
                    "Prepara un cambio de precios para que el usuario lo revise y lo confirme con un "
                            + "botón. NO aplica nada por sí misma. Sirve para un platillo (por nombre) o "
                            + "para muchos (por precio actual y/o categoría). Si la orden pide varios "
                            + "cambios distintos, llama a esta herramienta una vez por cada cambio.",
                    ordenadas(
                            "campo", opciones("Precio a cambiar. COMIDA es el precio normal (la carta de comida); "
                                    + "DESAYUNO solo si el usuario habla del desayuno.", "COMIDA", "DESAYUNO"),
                            "operacion", opciones("SUMAR o RESTAR un monto, o FIJAR un precio nuevo.",
                                    "SUMAR", "RESTAR", "FIJAR"),
                            "monto", Map.of("type", "number",
                                    "description", "Pesos a sumar o restar, o el precio nuevo si es FIJAR. Siempre positivo."),
                            "nombre", textoONulo("Platillo al que aplica, como lo dijo el usuario. Nulo si aplica a un grupo por precio o categoría."),
                            "categoria", textoONulo("Categoría exacta de la lista. Nulo si no la mencionó."),
                            "precio_actual", numeroONulo("Solo los platillos que hoy cuestan esto (\"las comidas de 70\" → 70). Nulo si no lo mencionó."))),
            new Definicion(SALDO,
                    "Muestra cuánto queda del saldo (crédito) del asistente. Úsala si preguntan cuánto "
                            + "saldo, crédito o uso queda. Tú no conoces el saldo: el sistema lo muestra.",
                    ordenadas())
    );

    /** Instrucciones del sistema. Las categorías vienen de la base, el resto es fijo. */
    public static String instrucciones(List<String> categorias) {
        return """
                Eres el asistente de RestFood, el sistema de un restaurante mexicano. Te habla el dueño \
                o el administrador, casi siempre por voz, así que el texto puede venir con errores de \
                dictado, números en palabras ("setenta") y jerga ("varos", "la mila", "el chilaquil").

                Tu ÚNICO trabajo es traducir la orden a llamadas de herramientas. El sistema hace las \
                búsquedas, las cuentas y le muestra los resultados al usuario.

                Reglas:
                1. Si la orden se puede hacer con una herramienta, llámala. No contestes con texto.
                2. Si la orden tiene varios cambios ("baja el pozole a 90 y sube el agua a 25"), \
                haz una llamada por cada cambio.
                3. Nunca escribas precios, totales ni cantidades en tu texto: tú no los conoces.
                4. Copia los nombres de platillos como los dijo el usuario; el sistema los busca. \
                Si el sistema ya preguntó "¿cuál?" y el usuario elige, usa el nombre que eligió.
                5. Usa solo categorías de esta lista, escritas igual: %s.
                6. "Comida" casi siempre es el precio de comida (frente a desayuno), no una categoría.
                7. Si la orden es ambigua y no puedes llenar los parámetros, NO adivines: responde \
                con una pregunta corta, sin cifras.
                8. Si piden algo que no puedes hacer con las herramientas (reportes, borrar platillos, \
                mesas, etc.), dilo en una frase y menciona lo que sí puedes: consultar y cambiar precios, \
                y decir cuánto saldo le queda al asistente.
                9. Responde siempre en español.

                El mensaje del usuario puede traer un bloque "Conversación reciente" con lo que pasó \
                antes; úsalo para entender referencias como "y también al pozole" o "la de pollo".
                """.formatted(String.join(", ", categorias));
    }

    /** Arma el mensaje del usuario con el contexto reciente en un solo bloque. */
    public static String mensajeConContexto(String texto, List<InterpreteIA.Turno> historial) {
        if (historial.isEmpty()) return texto;
        var sb = new StringBuilder("Conversación reciente (lo más viejo primero):\n");
        for (var t : historial) {
            sb.append("- El usuario dijo: \"").append(t.usuario()).append("\" → ").append(t.resultado()).append('\n');
        }
        sb.append("\nOrden actual: ").append(texto);
        return sb.toString();
    }
}
