package restaurante.api.asistente;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import restaurante.api.asistente.SaldoAsistente.DatosSaldo;
import restaurante.api.asistente.SaldoAsistente.Nivel;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class SaldoAsistenteTest {

    static final BigDecimal CINCO = new BigDecimal("5");
    static final BigDecimal ENTRADA = new BigDecimal("0.10");
    static final BigDecimal SALIDA = new BigDecimal("0.50");

    static DatosSaldo con(long entrada, long salida) {
        return SaldoAsistente.calcular(entrada, salida, CINCO, ENTRADA, SALIDA);
    }

    @Test @DisplayName("sin uso queda 100%")
    void nuevo() {
        assertEquals(new DatosSaldo(100, Nivel.OK), con(0, 0));
    }

    @Test @DisplayName("$1 gastado de $5 → 80%: 5M tokens de entrada ($0.50) + 1M de salida ($0.50)")
    void ochenta() {
        assertEquals(new DatosSaldo(80, Nivel.OK), con(5_000_000, 1_000_000));
    }

    @Test @DisplayName("se redondea hacia abajo: avisar antes, no después")
    void haciaAbajo() {
        // Gastado $0.0003 → 99.994% → 99, no 100.
        assertEquals(99, con(2_000, 200).porcentajeRestante());
    }

    @Test @DisplayName("niveles para el color de la barra y nunca menos de 0")
    void niveles() {
        assertEquals(new DatosSaldo(30, Nivel.BAJO), con(35_000_000, 0)); // $3.50 gastado: justo 30% → ya es BAJO
        assertEquals(Nivel.CRITICO, con(46_000_000, 0).nivel());
        assertEquals(new DatosSaldo(0, Nivel.CRITICO), con(90_000_000, 0));
    }

    @Test @DisplayName("la frase para voz da un aproximado en múltiplos de 5 y nunca dinero")
    void frase() {
        assertEquals("Queda alrededor del 80% del saldo del asistente.", SaldoAsistente.frase(new DatosSaldo(83, Nivel.OK)));
        assertEquals("Queda el 100% del saldo del asistente.", SaldoAsistente.frase(new DatosSaldo(100, Nivel.OK)));
        assertTrue(SaldoAsistente.frase(new DatosSaldo(22, Nivel.BAJO)).endsWith("Conviene recargar pronto."));
        assertTrue(SaldoAsistente.frase(new DatosSaldo(0, Nivel.CRITICO)).contains("Se acabó"));
        for (int p = 0; p <= 100; p++) assertFalse(SaldoAsistente.frase(new DatosSaldo(p, Nivel.OK)).contains("$"));
    }
}
