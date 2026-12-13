package restaurante.api.asistente;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import restaurante.api.orden.Estatus;
import restaurante.api.orden.Servicio;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/**
 * Las consultas de venta del asistente. Reglas de los datos de RestFood:
 * solo una orden PAGADA es venta, cuenta por su fecha de cierre, y el dinero
 * de un platillo es su subtotal congelado al venderse (no el precio de hoy).
 * La app guarda y compara con el mismo reloj, así que aquí no hay desfase de
 * zona horaria que corregir (eso solo aplica al SQL escrito a mano).
 */
@Repository
@Transactional(readOnly = true)
public class ConsultasVentas {

    @PersistenceContext private EntityManager em;

    public record Resumen(long ordenes, BigDecimal total, BigDecimal desayuno, BigDecimal comida, long diasConVenta) {}
    public record VentaPlatillo(String nombre, String categoria, long cantidad, BigDecimal total) {}
    public record VentaPersona(String nombre, String rol, long ordenes, BigDecimal total) {}

    private static LocalDateTime inicio(Periodo p) { return p.desde().atStartOfDay(); }
    private static LocalDateTime fin(Periodo p) { return p.hasta().atTime(LocalTime.MAX); }

    public Resumen resumen(Periodo p) {
        return resumenEntre(inicio(p), fin(p));
    }

    /** Igual que {@link #resumen}, pero entre dos momentos: "hoy hasta ahorita". */
    public Resumen resumenEntre(LocalDateTime desde, LocalDateTime hasta) {
        List<Object[]> filas = em.createQuery("""
                SELECT o.servicio, COUNT(o), COALESCE(SUM(o.total), 0)
                FROM orden o
                WHERE o.estatus = :pagada AND o.fechaCierre BETWEEN :inicio AND :fin
                GROUP BY o.servicio""", Object[].class)
                .setParameter("pagada", Estatus.PAGADA).setParameter("inicio", desde).setParameter("fin", hasta)
                .getResultList();
        long ordenes = 0;
        BigDecimal desayuno = BigDecimal.ZERO, comida = BigDecimal.ZERO;
        for (var f : filas) {
            ordenes += (Long) f[1];
            var total = (BigDecimal) f[2];
            if (f[0] == Servicio.DESAYUNO) desayuno = desayuno.add(total); else comida = comida.add(total);
        }
        // Días distintos con al menos una venta: se cuentan en Java para no
        // depender de funciones de fecha propias de MySQL en JPQL.
        List<LocalDateTime> cierres = em.createQuery("""
                SELECT o.fechaCierre FROM orden o
                WHERE o.estatus = :pagada AND o.fechaCierre BETWEEN :inicio AND :fin""", LocalDateTime.class)
                .setParameter("pagada", Estatus.PAGADA).setParameter("inicio", desde).setParameter("fin", hasta)
                .getResultList();
        long dias = cierres.stream().map(LocalDateTime::toLocalDate).distinct().count();
        return new Resumen(ordenes, desayuno.add(comida), desayuno, comida, dias);
    }

    /** Una cuenta cobrada: cuándo se abrió (la hora en que llegó la gente) y cuánto pagó. */
    public record Cuenta(LocalDateTime abierta, BigDecimal total) {}

    public List<Cuenta> cuentas(Periodo p, Servicio servicio) {
        return em.createQuery("""
                SELECT o.fecha_apertura, o.total FROM orden o
                WHERE o.estatus = :pagada AND o.fechaCierre BETWEEN :inicio AND :fin
                  AND (:servicio IS NULL OR o.servicio = :servicio)""", Object[].class)
                .setParameter("pagada", Estatus.PAGADA).setParameter("inicio", inicio(p)).setParameter("fin", fin(p))
                .setParameter("servicio", servicio)
                .getResultList().stream()
                .map(f -> new Cuenta((LocalDateTime) f[0], f[1] == null ? BigDecimal.ZERO : (BigDecimal) f[1]))
                .toList();
    }

    /** {@code servicio} null = los dos turnos. */
    public List<VentaPlatillo> porPlatillo(Periodo p, Servicio servicio) {
        return em.createQuery("""
                SELECT pr.nombre, c.nombre, SUM(d.cantidad), COALESCE(SUM(d.subtotal), 0)
                FROM ordenDetalle d JOIN d.orden o JOIN d.producto pr JOIN pr.categoria c
                WHERE o.estatus = :pagada AND o.fechaCierre BETWEEN :inicio AND :fin
                  AND (:servicio IS NULL OR o.servicio = :servicio)
                GROUP BY pr.id_productos, pr.nombre, c.nombre""", Object[].class)
                .setParameter("pagada", Estatus.PAGADA).setParameter("inicio", inicio(p)).setParameter("fin", fin(p))
                .setParameter("servicio", servicio)
                .getResultList().stream()
                .map(f -> new VentaPlatillo((String) f[0], (String) f[1], ((Number) f[2]).longValue(), (BigDecimal) f[3]))
                .toList();
    }

    /** {@code servicio} null = los dos turnos. */
    public List<VentaPersona> porPersona(Periodo p, Servicio servicio) {
        return em.createQuery("""
                SELECT u.nombre, u.rol, COUNT(o), COALESCE(SUM(o.total), 0)
                FROM orden o JOIN o.usuario u
                WHERE o.estatus = :pagada AND o.fechaCierre BETWEEN :inicio AND :fin
                  AND (:servicio IS NULL OR o.servicio = :servicio)
                GROUP BY u.id_usuarios, u.nombre, u.rol""", Object[].class)
                .setParameter("pagada", Estatus.PAGADA).setParameter("inicio", inicio(p)).setParameter("fin", fin(p))
                .setParameter("servicio", servicio)
                .getResultList().stream()
                .map(f -> new VentaPersona((String) f[0], String.valueOf(f[1]), (Long) f[2], (BigDecimal) f[3]))
                .toList();
    }
}
