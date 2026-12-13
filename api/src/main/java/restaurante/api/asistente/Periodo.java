package restaurante.api.asistente;

import restaurante.api.infra.errores.ValidacionException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/**
 * Un rango de días (ambos incluidos) con su nombre para mostrarlo.
 *
 * El modelo NO calcula fechas: solo dice qué tipo de periodo pidió el usuario
 * ("el mes pasado" → MES_PASADO) y, si nombró uno concreto, el mes o la fecha
 * tal como los dijo. Las cuentas de calendario se hacen aquí.
 */
public record Periodo(LocalDate desde, LocalDate hasta, String nombre) {

    public enum Tipo { HOY, AYER, ESTA_SEMANA, SEMANA_PASADA, ESTE_MES, MES_PASADO, MES, DIA, RANGO, DIA_SEMANA, ULTIMOS_DIAS }

    static final Locale ES = Locale.forLanguageTag("es-MX");
    /** Un reporte por voz no necesita más; evita consultas de años completos por un dedazo. */
    static final int MAX_DIAS = 366;

    public static Periodo resolver(Tipo tipo, Integer mes, Integer anio, LocalDate fecha, LocalDate fechaFin, LocalDate hoy) {
        return resolver(tipo, mes, anio, fecha, fechaFin, null, null, hoy);
    }

    /**
     * @param diaSemana para DIA_SEMANA ("el lunes", "el sábado pasado"): el más reciente ANTES de hoy.
     *                  Un sábado, "el sábado" es el de hace una semana; para hoy se usa HOY.
     * @param dias      para ULTIMOS_DIAS ("los últimos 7 días"): incluye hoy.
     */
    public static Periodo resolver(Tipo tipo, Integer mes, Integer anio, LocalDate fecha, LocalDate fechaFin,
                                   DayOfWeek diaSemana, Integer dias, LocalDate hoy) {
        return switch (tipo) {
            case DIA_SEMANA -> {
                if (diaSemana == null) throw new ValidacionException("¿Qué día de la semana?");
                var d = hoy.minusDays(1).with(TemporalAdjusters.previousOrSame(diaSemana));
                yield dia(d, nombreDia(d));
            }
            case ULTIMOS_DIAS -> {
                if (dias == null || dias < 1) throw new ValidacionException("¿Cuántos días?");
                if (dias > MAX_DIAS) throw new ValidacionException("El periodo es demasiado largo: máximo " + MAX_DIAS + " días.");
                yield new Periodo(hoy.minusDays(dias - 1L), hoy, dias == 1 ? "hoy" : "los últimos " + dias + " días");
            }
            case HOY -> dia(hoy, "hoy");
            case AYER -> dia(hoy.minusDays(1), "ayer");
            case ESTA_SEMANA -> {
                var lunes = hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                yield new Periodo(lunes, hoy, "esta semana");
            }
            case SEMANA_PASADA -> {
                var lunes = hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
                yield new Periodo(lunes, lunes.plusDays(6), "la semana pasada");
            }
            case ESTE_MES -> new Periodo(hoy.withDayOfMonth(1), hoy, "este mes");
            case MES_PASADO -> mes(YearMonth.from(hoy).minusMonths(1));
            case MES -> {
                if (mes == null || mes < 1 || mes > 12) throw new ValidacionException("¿De qué mes? Dime el nombre del mes.");
                // Sin año: el último mes con ese nombre que ya empezó (en enero, "diciembre" es el del año pasado).
                int a = anio != null ? anio : (mes <= hoy.getMonthValue() ? hoy.getYear() : hoy.getYear() - 1);
                var ym = YearMonth.of(a, mes);
                if (ym.atDay(1).isAfter(hoy)) throw new ValidacionException("Ese mes todavía no empieza.");
                var p = mes(ym);
                yield p.hasta().isAfter(hoy) ? new Periodo(p.desde(), hoy, p.nombre() + " (hasta hoy)") : p;
            }
            case DIA -> {
                if (fecha == null) throw new ValidacionException("¿De qué día? Dime la fecha.");
                yield dia(fecha, nombreDia(fecha));
            }
            case RANGO -> {
                if (fecha == null || fechaFin == null) throw new ValidacionException("Dime desde qué día y hasta qué día.");
                if (fechaFin.isBefore(fecha)) throw new ValidacionException("La fecha final es anterior a la inicial.");
                yield new Periodo(fecha, fechaFin, "del " + nombreDia(fecha) + " al " + nombreDia(fechaFin));
            }
        };
    }

    public Periodo {
        if (ChronoUnit.DAYS.between(desde, hasta) + 1 > MAX_DIAS) {
            throw new ValidacionException("El periodo es demasiado largo: máximo " + MAX_DIAS + " días.");
        }
    }

    /**
     * El periodo inmediato anterior para comparar. Un mes completo se compara con
     * el mes completo anterior; un mes en curso, con los mismos días del mes
     * anterior (del 1 al 12 contra del 1 al 12); un día, con el mismo día de la
     * semana anterior; lo demás, con el mismo número de días justo antes.
     */
    public Periodo anterior() {
        boolean empiezaEnUno = desde.getDayOfMonth() == 1;
        if (empiezaEnUno && YearMonth.from(desde).equals(YearMonth.from(hasta))) {
            var ym = YearMonth.from(desde).minusMonths(1);
            boolean completo = hasta.equals(YearMonth.from(desde).atEndOfMonth());
            if (completo) return mes(ym);
            int dia = Math.min(hasta.getDayOfMonth(), ym.lengthOfMonth());
            return new Periodo(ym.atDay(1), ym.atDay(dia), "los mismos días de " + nombreMes(ym));
        }
        long dias = dias();
        // Un día se compara con el mismo día de la semana anterior: un sábado
        // contra un viernes no dice nada en un restaurante.
        if (dias == 1) {
            var d = desde.minusWeeks(1);
            return dia(d, "el " + nombreDia(d));
        }
        var fin = desde.minusDays(1);
        var inicio = fin.minusDays(dias - 1);
        return new Periodo(inicio, fin, dias == 1 ? nombreDia(inicio) : "los " + dias + " días anteriores");
    }

    public long dias() { return ChronoUnit.DAYS.between(desde, hasta) + 1; }

    /** Días en que el restaurante abre: los domingos no hay servicio. */
    public long diasDeServicio() {
        long n = 0;
        for (var d = desde; !d.isAfter(hasta); d = d.plusDays(1)) if (d.getDayOfWeek() != DayOfWeek.SUNDAY) n++;
        return n;
    }

    static Periodo mes(YearMonth ym) {
        return new Periodo(ym.atDay(1), ym.atEndOfMonth(), nombreMes(ym));
    }

    static Periodo dia(LocalDate d, String nombre) { return new Periodo(d, d, nombre); }

    static String nombreMes(YearMonth ym) {
        return ym.getMonth().getDisplayName(TextStyle.FULL, ES) + " " + ym.getYear();
    }

    static String nombreDia(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, ES) + " " + d.getDayOfMonth() + " de "
                + d.getMonth().getDisplayName(TextStyle.FULL, ES);
    }

    private static final String[] MESES_CORTOS = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"};

    /**
     * "2 may 2026" o "2 may" (sin año). A mano y no con el patrón MMM: cada
     * versión de Java abrevia distinto ("may" en 21, "may." en 17) y el CI corre
     * con otra que el servidor.
     */
    static String fechaCorta(LocalDate f, boolean conAnio) {
        return f.getDayOfMonth() + " " + MESES_CORTOS[f.getMonthValue() - 1] + (conAnio ? " " + f.getYear() : "");
    }
}
