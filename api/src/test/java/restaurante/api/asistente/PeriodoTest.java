package restaurante.api.asistente;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import restaurante.api.asistente.Periodo.Tipo;
import restaurante.api.infra.errores.ValidacionException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** Las fechas las calcula el código, no el modelo: aquí se prueban esas cuentas. */
class PeriodoTest {

    // Sábado 12 de diciembre de 2026.
    static final LocalDate HOY = LocalDate.of(2026, 12, 12);

    static Periodo p(Tipo tipo) { return Periodo.resolver(tipo, null, null, null, null, HOY); }

    static void rango(Periodo p, String desde, String hasta) {
        assertEquals(LocalDate.parse(desde), p.desde());
        assertEquals(LocalDate.parse(hasta), p.hasta());
    }

    @Test @DisplayName("hoy, ayer, esta semana (desde el lunes) y la semana pasada (lunes a domingo)")
    void relativos() {
        rango(p(Tipo.HOY), "2026-12-12", "2026-12-12");
        rango(p(Tipo.AYER), "2026-12-11", "2026-12-11");
        rango(p(Tipo.ESTA_SEMANA), "2026-12-07", "2026-12-12");
        rango(p(Tipo.SEMANA_PASADA), "2026-11-30", "2026-12-06");
        rango(p(Tipo.ESTE_MES), "2026-12-01", "2026-12-12");
        rango(p(Tipo.MES_PASADO), "2026-11-01", "2026-11-30");
        assertEquals("noviembre 2026", p(Tipo.MES_PASADO).nombre());
    }

    @Test @DisplayName("un mes sin año es el último que ya empezó; uno futuro se rechaza")
    void mesPorNombre() {
        rango(Periodo.resolver(Tipo.MES, 10, null, null, null, HOY), "2026-10-01", "2026-10-31");
        // En enero, "diciembre" es el del año pasado.
        rango(Periodo.resolver(Tipo.MES, 12, null, null, null, LocalDate.of(2027, 1, 5)), "2026-12-01", "2026-12-31");
        // El mes en curso se corta en hoy.
        rango(Periodo.resolver(Tipo.MES, 12, 2026, null, null, HOY), "2026-12-01", "2026-12-12");
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.MES, 1, 2027, null, null, HOY));
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.MES, 13, null, null, null, HOY));
    }

    @Test @DisplayName("la comparación: mes completo contra mes completo, mes en curso contra los mismos días")
    void anterior() {
        rango(p(Tipo.MES_PASADO).anterior(), "2026-10-01", "2026-10-31");
        rango(p(Tipo.ESTE_MES).anterior(), "2026-11-01", "2026-11-12");
        rango(p(Tipo.SEMANA_PASADA).anterior(), "2026-11-23", "2026-11-29");
        rango(p(Tipo.HOY).anterior(), "2026-12-05", "2026-12-05"); // sábado contra sábado
        assertEquals("el sábado 5 de diciembre", p(Tipo.HOY).anterior().nombre());
        // 31 de marzo en curso contra febrero, que no tiene 31.
        var marzo = Periodo.resolver(Tipo.ESTE_MES, null, null, null, null, LocalDate.of(2027, 3, 31));
        rango(marzo.anterior(), "2027-02-01", "2027-02-28");
    }

    @Test @DisplayName("\"el lunes\" es el más reciente antes de hoy; un sábado, \"el sábado\" es el de hace una semana")
    void diaDeLaSemana() {
        rango(Periodo.resolver(Tipo.DIA_SEMANA, null, null, null, null, java.time.DayOfWeek.MONDAY, null, HOY), "2026-12-07", "2026-12-07");
        rango(Periodo.resolver(Tipo.DIA_SEMANA, null, null, null, null, java.time.DayOfWeek.SATURDAY, null, HOY), "2026-12-05", "2026-12-05");
        rango(Periodo.resolver(Tipo.DIA_SEMANA, null, null, null, null, java.time.DayOfWeek.FRIDAY, null, HOY), "2026-12-11", "2026-12-11");
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.DIA_SEMANA, null, null, null, null, null, null, HOY));
    }

    @Test @DisplayName("\"los últimos 7 días\" incluye hoy y se compara con los 7 anteriores")
    void ultimosDias() {
        var siete = Periodo.resolver(Tipo.ULTIMOS_DIAS, null, null, null, null, null, 7, HOY);
        rango(siete, "2026-12-06", "2026-12-12");
        assertEquals("los últimos 7 días", siete.nombre());
        rango(siete.anterior(), "2026-11-29", "2026-12-05");
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.ULTIMOS_DIAS, null, null, null, null, null, 0, HOY));
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.ULTIMOS_DIAS, null, null, null, null, null, 400, HOY));
    }

    @Test @DisplayName("rangos inválidos o enormes se rechazan; los domingos no cuentan como días de servicio")
    void limites() {
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.RANGO, null, null,
                LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-01"), HOY));
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.RANGO, null, null,
                LocalDate.parse("2024-01-01"), LocalDate.parse("2026-01-01"), HOY));
        assertThrows(ValidacionException.class, () -> Periodo.resolver(Tipo.DIA, null, null, null, null, HOY));
        // Noviembre 2026 tiene 5 domingos.
        assertEquals(25, p(Tipo.MES_PASADO).diasDeServicio());
        assertEquals("jueves 5 de noviembre", Periodo.resolver(Tipo.DIA, null, null, LocalDate.parse("2026-11-05"), null, HOY).nombre());
    }
}
