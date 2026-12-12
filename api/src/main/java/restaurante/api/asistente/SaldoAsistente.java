package restaurante.api.asistente;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Cuánto queda del crédito del asistente, como PORCENTAJE. Nunca sale dinero
 * hacia la pantalla ni hacia el modelo: lo pidió David.
 *
 * Es una estimación hecha por código: tokens registrados en la bitácora desde la
 * última recarga × precio del modelo. No cuenta llamadas hechas fuera de la app
 * (por ejemplo, la prueba en vivo), así que la consola de Anthropic manda si
 * difieren.
 */
@Service
public class SaldoAsistente {

    public enum Nivel { OK, BAJO, CRITICO }

    /** Lo único que se publica: un porcentaje entero y un nivel para el color de la barra. */
    public record DatosSaldo(int porcentajeRestante, Nivel nivel) {}

    private static final BigDecimal MILLON = BigDecimal.valueOf(1_000_000);

    @Autowired private BitacoraAsistenteRepository bitacora;
    @Value("${asistente.presupuesto-usd:5}") private BigDecimal presupuesto;
    @Value("${asistente.presupuesto-desde:2026-12-12}") private LocalDate desde;
    @Value("${asistente.precio-entrada-mtok:0.10}") private BigDecimal precioEntrada;
    @Value("${asistente.precio-salida-mtok:0.50}") private BigDecimal precioSalida;

    public DatosSaldo saldo() {
        var tokens = bitacora.sumarTokensDesde(desde.atStartOfDay());
        return calcular(tokens[0], tokens[1], presupuesto, precioEntrada, precioSalida);
    }

    static DatosSaldo calcular(long entrada, long salida, BigDecimal presupuesto,
                              BigDecimal precioEntrada, BigDecimal precioSalida) {
        if (presupuesto.signum() <= 0) return new DatosSaldo(0, Nivel.CRITICO);
        var gastado = BigDecimal.valueOf(entrada).multiply(precioEntrada)
                .add(BigDecimal.valueOf(salida).multiply(precioSalida))
                .divide(MILLON, MathContext.DECIMAL64);
        var restante = BigDecimal.ONE.subtract(gastado.divide(presupuesto, MathContext.DECIMAL64));
        // Hacia abajo: es mejor avisar un poco antes que un poco tarde.
        int porcentaje = restante.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.FLOOR).intValue();
        porcentaje = Math.max(0, Math.min(100, porcentaje));
        var nivel = porcentaje > 30 ? Nivel.OK : porcentaje > 10 ? Nivel.BAJO : Nivel.CRITICO;
        return new DatosSaldo(porcentaje, nivel);
    }

    /** Para voz: "alrededor del 85%", redondeado a múltiplos de 5 hacia abajo. */
    static String frase(DatosSaldo saldo) {
        int p = saldo.porcentajeRestante();
        if (p == 0) return "Se acabó el saldo del asistente. Hay que recargar crédito.";
        if (p < 5) return "Queda menos del 5% del saldo del asistente. Conviene recargar pronto.";
        int aprox = p / 5 * 5;
        String base = (p == 100 ? "Queda el 100%" : "Queda alrededor del " + aprox + "%") + " del saldo del asistente.";
        return saldo.nivel() == Nivel.OK ? base : base + " Conviene recargar pronto.";
    }
}
