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
    public static final String VENTAS = "consultar_ventas";
    public static final String PLATILLOS_VENDIDOS = "consultar_platillos_vendidos";
    public static final String VENTAS_PERSONA = "consultar_ventas_por_persona";
    public static final String CANCELADOS = "consultar_platillos_cancelados";
    public static final String ALTA = "proponer_alta_platillo";
    public static final String ESTADO = "proponer_estado_platillo";
    public static final String HISTORIAL = "consultar_historial_precios";
    public static final String MESAS = "consultar_mesas";
    public static final String ASIGNAR = "proponer_asignar_mesas";
    public static final String CUBRIR = "proponer_cubrir_turno";
    public static final String COMO_VAMOS = "consultar_como_vamos_hoy";
    public static final String HORAS_PICO = "consultar_horas_pico";
    public static final String OLVIDADAS = "consultar_mesas_olvidadas";
    public static final String SALUD = "consultar_salud_sistema";

    /** {@code soloDev}: la herramienta ni siquiera se le ofrece al modelo si quien pregunta no es DEV. */
    public record Definicion(String nombre, String descripcion, Map<String, Object> propiedades, boolean soloDev) {
        public Definicion(String nombre, String descripcion, Map<String, Object> propiedades) {
            this(nombre, descripcion, propiedades, false);
        }

        /** Estrictas solo las que proponen cambios (ver InterpreteClaude.aTool). */
        public boolean estricta() { return nombre.startsWith("proponer_"); }
    }

    /** Las que se le ofrecen al modelo según el rol de quien pregunta. */
    /** Límite de la API: parámetros que admiten null, sumando TODOS los esquemas estrictos. */
    static final int MAX_NULABLES_ESTRICTOS = 16;

    public static List<Definicion> para(boolean dev) {
        return TODAS.stream().filter(d -> dev || !d.soloDev()).toList();
    }

    public static boolean esSoloDev(String nombre) {
        return TODAS.stream().anyMatch(d -> d.nombre().equals(nombre) && d.soloDev());
    }

    private static Map<String, Object> textoONulo(String descripcion) {
        return Map.of("type", List.of("string", "null"), "description", descripcion);
    }

    private static Map<String, Object> numeroONulo(String descripcion) {
        return Map.of("type", List.of("number", "null"), "description", descripcion);
    }

    private static Map<String, Object> opciones(String descripcion, String... valores) {
        return Map.of("type", "string", "enum", List.of(valores), "description", descripcion);
    }

    private static Map<String, Object> enteroONulo(String descripcion) {
        return Map.of("type", List.of("integer", "null"), "description", descripcion);
    }

    private static Map<String, Object> listaDeTextos(String descripcion) {
        return Map.of("type", "array", "items", Map.of("type", "string"), "description", descripcion);
    }

    /**
     * El periodo de un reporte. El modelo solo clasifica lo que dijo el usuario;
     * las fechas exactas las calcula {@link Periodo}.
     */
    private static Object[] periodo() {
        return new Object[]{
                "periodo", opciones("Periodo que pidió el usuario. MES es un mes por nombre (\"noviembre\"); DIA, una "
                        + "fecha con número (\"el 5 de noviembre\"); RANGO, \"del 1 al 15 de noviembre\"; "
                        + "DIA_SEMANA, un día por su nombre sin número (\"el lunes\", \"el sábado pasado\"); "
                        + "ULTIMOS_DIAS, \"los últimos 7 días\". Si no dijo periodo, usa HOY.",
                        "HOY", "AYER", "ESTA_SEMANA", "SEMANA_PASADA", "ESTE_MES", "MES_PASADO", "MES", "DIA", "RANGO",
                        "DIA_SEMANA", "ULTIMOS_DIAS"),
                // Texto y no enum: un enum con null es una combinación menos común en modo estricto,
                // y si la API la rechazara caería TODO el asistente. El backend valida el valor.
                "dia_semana", textoONulo("Solo si periodo es DIA_SEMANA: LUNES, MARTES, MIERCOLES, JUEVES, VIERNES, "
                        + "SABADO o DOMINGO, en mayúsculas y sin acento. Nulo si no."),
                "dias", enteroONulo("Solo si periodo es ULTIMOS_DIAS: cuántos días (\"la última semana\" → 7). Nulo si no."),
                "mes", enteroONulo("Solo si periodo es MES: número del mes (1-12). Nulo si no."),
                "anio", enteroONulo("Solo si el usuario dijo el año. Nulo si no lo dijo."),
                "fecha", textoONulo("Solo para DIA o RANGO: fecha (inicial) en formato AAAA-MM-DD. Nulo si no."),
                "fecha_fin", textoONulo("Solo para RANGO: fecha final en formato AAAA-MM-DD. Nulo si no.")};
    }

    private static Map<String, Object> servicio() {
        return opciones("DESAYUNO o COMIDA si preguntó solo por un turno (\"en el desayuno\"); si no, AMBOS.",
                "AMBOS", "DESAYUNO", "COMIDA");
    }

    private static Object[] mas(Object[] a, Object... b) {
        var todo = new Object[a.length + b.length];
        System.arraycopy(a, 0, todo, 0, a.length);
        System.arraycopy(b, 0, todo, a.length, b.length);
        return todo;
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
                    ordenadas()),

            // ── Ventas y reportes (solo lectura) ──
            new Definicion(VENTAS,
                    "Reporte de ventas de un periodo: total, cuentas cobradas, ticket promedio, comida contra "
                            + "desayuno y comparación con el periodo anterior. Para \"¿cuánto vendimos?\", \"¿cómo nos fue "
                            + "el mes pasado?\", \"el corte de hoy\". Tú no conoces las cifras: el sistema las muestra.",
                    ordenadas(periodo())),
            new Definicion(PLATILLOS_VENDIDOS,
                    "Lo más (o lo menos) vendido de un periodo, por platillo. Para \"¿qué es lo que más se vende?\", "
                            + "\"¿qué no se vende?\", \"top 5 de bebidas\".",
                    ordenadas(mas(periodo(),
                            "orden", opciones("MAS para lo más vendido, MENOS para lo menos vendido.", "MAS", "MENOS"),
                            "servicio", servicio(),
                            "categoria", textoONulo("Categoría exacta de la lista, si la mencionó. Nulo si no."),
                            "cuantos", enteroONulo("Cuántos platillos mostrar si lo dijo (\"top 5\" → 5). Nulo si no.")))),
            new Definicion(VENTAS_PERSONA,
                    "Ventas por mesera o repartidor en un periodo: cuentas y total de cada uno. Para \"¿quién vendió "
                            + "más?\", \"¿cuánto vendió Ana esta semana?\".",
                    ordenadas(mas(periodo(),
                            "nombre", textoONulo("Nombre de la persona si preguntó por una. Nulo para ver a todos."),
                            "servicio", servicio()))),
            new Definicion(CANCELADOS,
                    "Platillos cancelados en un periodo, por persona y el más cancelado.",
                    ordenadas(periodo())),

            // ── Carta ──
            new Definicion(ALTA,
                    "Prepara el alta de un platillo nuevo en la carta para que el usuario la confirme. NO aplica nada. "
                            + "Si falta la categoría o el precio, pregunta en vez de inventarlos.",
                    ordenadas(
                            "nombre", Map.of("type", "string", "description", "Nombre del platillo nuevo, como lo dijo el usuario."),
                            "categoria", textoONulo("Categoría exacta de la lista. Nulo si no la dijo."),
                            "precio_comida", numeroONulo("Precio de comida en pesos, si lo dijo. Nulo si no."),
                            "precio_desayuno", numeroONulo("Precio de desayuno en pesos, si lo dijo. Nulo si no."))),
            new Definicion(ESTADO,
                    "Prepara un cambio de estado de un platillo para que el usuario lo confirme. NO aplica nada. "
                            + "AGOTAR: se acabó por hoy (\"ya no hay pozole\"). DISPONIBLE: ya hay otra vez. "
                            + "QUITAR: sacarlo de la carta. REACTIVAR: regresar a la carta uno que se quitó.",
                    ordenadas(
                            "nombre", Map.of("type", "string", "description", "Platillo, como lo dijo el usuario."),
                            "accion", opciones("Qué hacer con el platillo.", "AGOTAR", "DISPONIBLE", "QUITAR", "REACTIVAR"))),
            new Definicion(HISTORIAL,
                    "Historial de cambios de precio de un platillo: cuándo cambió, de cuánto a cuánto y quién.",
                    ordenadas("nombre", Map.of("type", "string", "description", "Platillo, como lo dijo el usuario."))),

            // ── Mesas y personal ──
            new Definicion(MESAS,
                    "Muestra las mesas: cuáles están abiertas ahora, desde qué hora, quién las atiende y a quién "
                            + "están asignadas.",
                    ordenadas(
                            "filtro", opciones("ABIERTAS solo las que tienen cuenta abierta; TODAS para ver todas.", "ABIERTAS", "TODAS"),
                            "mesera", textoONulo("Solo las mesas asignadas a esta mesera, si la nombró. Nulo si no."))),
            new Definicion(ASIGNAR,
                    "Prepara la asignación de mesas a una mesera para que el usuario la confirme. NO aplica nada.",
                    ordenadas(
                            "mesas", listaDeTextos("Números de mesa sueltos tal como los dijo (\"la 3 y la 7\" → [\"3\",\"7\"]). "
                                    + "Lista vacía si dio un rango."),
                            "desde", enteroONulo("Si dio un rango (\"de la 1 a la 10\"), la primera. Nulo si no."),
                            "hasta", enteroONulo("Si dio un rango, la última. Nulo si no."),
                            "mesera", textoONulo("A quién se asignan, como lo dijo. Nulo solo si pidió dejarlas sin asignar."),
                            "dejar_sin_asignar", Map.of("type", "boolean",
                                    "description", "true solo si pidió dejar las mesas sin mesera. Si no, false."))),
            new Definicion(CUBRIR,
                    "Prepara que una mesera cubra el turno de otra: todas las mesas de la que falta pasan a la que cubre. "
                            + "El usuario lo confirma; NO aplica nada.",
                    ordenadas(
                            "de", Map.of("type", "string", "description", "La mesera que falta, como la nombró."),
                            "a", Map.of("type", "string", "description", "La mesera que la cubre, como la nombró."))),

            // ── El día a día ──
            new Definicion(COMO_VAMOS,
                    "Cómo va el día de hoy hasta este momento: lo vendido contra el mismo día de la semana pasada a "
                            + "la misma hora, cuentas cobradas y cuentas abiertas por cobrar. Para \"¿cómo vamos?\", "
                            + "\"¿cómo va el día?\", \"¿cuánto llevamos?\".",
                    ordenadas()),
            new Definicion(HORAS_PICO,
                    "A qué hora o qué día de la semana se vende más y menos (promedio por día). Para \"¿a qué hora "
                            + "se llena?\", \"¿cuál es el día más flojo?\". Si no dijo periodo, usa ULTIMOS_DIAS con 28.",
                    ordenadas(mas(periodo(),
                            "por", opciones("HORA para horas del día, DIA_SEMANA para días de la semana.", "HORA", "DIA_SEMANA"),
                            "servicio", servicio()))),
            new Definicion(OLVIDADAS,
                    "Cuentas que llevan mucho tiempo abiertas (por defecto más de 2 horas), incluidas las que se "
                            + "quedaron abiertas de días anteriores, y cuánto llevan sin pedir nada.",
                    ordenadas("minutos", enteroONulo("Si dijo un tiempo (\"más de una hora\" → 60). Nulo para 2 horas."))),

            // ── Solo para el DEV ──
            new Definicion(SALUD,
                    "Salud del sistema: versión desplegada, base de datos, último backup, chequeo automático, disco, "
                            + "impresoras, errores recientes y pantallas conectadas. Para \"¿está todo bien?\", "
                            + "\"¿cómo está el servidor?\", \"¿se hizo el backup?\".",
                    ordenadas(), true)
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
                8. Si piden algo que no puedes hacer con las herramientas (inventario, cancelar cuentas, \
                usuarios o contraseñas), dilo en una frase. NO digas dónde ni cómo se hace en el sistema: \
                no conoces sus pantallas y lo inventarías. Lo que sí puedes: precios, ventas y reportes \
                (incluido cómo vamos hoy y horas pico), alta/agotar/quitar platillos, historial de precios, \
                mesas y meseras (incluidas las olvidadas), y el saldo del asistente.
                9. Para fechas, NUNCA calcules: elige el tipo de periodo (HOY, MES_PASADO…) y el sistema \
                saca las fechas. Solo escribe una fecha AAAA-MM-DD si el usuario dijo un día concreto; el \
                mensaje trae la fecha de hoy para saber el año.
                10. Responde siempre en español.

                El mensaje del usuario puede traer un bloque "Conversación reciente" con lo que pasó \
                antes; úsalo para entender referencias como "y también al pozole" o "la de pollo".
                """.formatted(String.join(", ", categorias));
    }

    /** Arma el mensaje del usuario con el contexto reciente en un solo bloque. */
    public static String mensajeConContexto(String texto, List<InterpreteIA.Turno> historial) {
        return mensajeConContexto(texto, historial, null);
    }

    /** Con {@code hoy}, el mensaje empieza con la fecha: el modelo la necesita para el año de "el 5 de noviembre". */
    public static String mensajeConContexto(String texto, List<InterpreteIA.Turno> historial, java.time.LocalDate hoy) {
        String fecha = hoy == null ? "" : "Hoy es " + Periodo.nombreDia(hoy) + " de " + hoy.getYear() + " (" + hoy + ").\n";
        if (historial.isEmpty()) return fecha.isEmpty() ? texto : fecha + "\nOrden actual: " + texto;
        var sb = new StringBuilder(fecha).append("Conversación reciente (lo más viejo primero):\n");
        for (var t : historial) {
            sb.append("- El usuario dijo: \"").append(t.usuario()).append("\" → ").append(t.resultado()).append('\n');
        }
        sb.append("\nOrden actual: ").append(texto);
        return sb.toString();
    }
}
