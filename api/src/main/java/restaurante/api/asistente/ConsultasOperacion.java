package restaurante.api.asistente;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import restaurante.api.evento.TipoEvento;
import restaurante.api.orden.Estatus;
import restaurante.api.orden.Tipo;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Lo que está pasando ahora en el restaurante: las cuentas abiertas.
 *
 * Una cuenta abierta es PREPARANDO o SERVIDO: cocina la marca SERVIDO al
 * entregar los platillos, pero sigue ocupando la mesa hasta que se cobra
 * (igual que en OrdenService al cerrar).
 */
@Repository
@Transactional(readOnly = true)
public class ConsultasOperacion {

    @PersistenceContext private EntityManager em;

    public record CuentaAbierta(Long idOrden, Long idMesa, String mesa, Tipo tipo, Integer comanda, String atiende,
                                LocalDateTime abierta, LocalDateTime ultimoMovimiento, BigDecimal total) {
        /** "Mesa 5" o "Llevar #12". */
        public String nombre() {
            return mesa != null ? "Mesa " + mesa : "Llevar #" + comanda;
        }
    }

    public List<CuentaAbierta> cuentasAbiertas() {
        List<Object[]> filas = em.createQuery("""
                SELECT o.id_ordenes, m.id_mesas, m.numero, o.tipo, o.numero_comanda, u.nombre, o.fecha_apertura, o.total
                FROM orden o JOIN o.usuario u LEFT JOIN o.mesa m
                WHERE o.estatus IN :abiertas
                ORDER BY o.fecha_apertura""", Object[].class)
                .setParameter("abiertas", List.of(Estatus.PREPARANDO, Estatus.SERVIDO))
                .getResultList();
        if (filas.isEmpty()) return List.of();
        var ids = filas.stream().map(f -> (Long) f[0]).toList();
        // El último platillo pedido o cambiado: una mesa abierta hace horas pero que
        // sigue pidiendo no está olvidada; una que no pide nada desde hace rato, quizá sí.
        Map<Long, LocalDateTime> ultimo = new HashMap<>();
        em.createQuery("""
                SELECT e.orden.id_ordenes, MAX(e.timestamp) FROM EventoOrden e
                WHERE e.orden.id_ordenes IN :ids AND e.tipoEvento IN :tipos
                GROUP BY e.orden.id_ordenes""", Object[].class)
                .setParameter("ids", ids)
                .setParameter("tipos", List.of(TipoEvento.MESA_ABIERTA, TipoEvento.PLATILLO_NUEVO, TipoEvento.PLATILLO_MODIFICADO))
                .getResultList()
                .forEach(f -> ultimo.put((Long) f[0], (LocalDateTime) f[1]));
        return filas.stream().map(f -> {
            var abierta = (LocalDateTime) f[6];
            return new CuentaAbierta((Long) f[0], (Long) f[1], (String) f[2], (Tipo) f[3], (Integer) f[4], (String) f[5],
                    abierta, ultimo.getOrDefault((Long) f[0], abierta), f[7] == null ? BigDecimal.ZERO : (BigDecimal) f[7]);
        }).toList();
    }
}
