package restaurante.api.asistente;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import restaurante.api.asistente.Cambio.AccionPlatillo;
import restaurante.api.categoria.Categoria;
import restaurante.api.categoria.CategoriaRepository;
import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.precio.CampoPrecio;
import restaurante.api.precio.HistorialPrecioService;
import restaurante.api.producto.*;
import restaurante.api.usuario.Usuario;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

import static restaurante.api.asistente.Parametros.*;

/**
 * La carta más allá de los precios: dar de alta, agotar, quitar y reactivar
 * platillos, y ver el historial de precios. Los platillos del día quedan fuera:
 * esos los maneja el repartidor desde su pantalla, con su tope por categoría.
 */
@Component
public class CartaAsistente {

    static final int MAX_HISTORIAL = 15;

    @Autowired private ProductoRepository productos;
    @Autowired private CategoriaRepository categorias;
    @Autowired private ProductoService productoService;
    @Autowired private HistorialPrecioService historial;
    @Autowired private PropuestasPendientes propuestas;

    // ───────────────────────── alta ─────────────────────────

    Tarjeta alta(Map<String, Object> p, Usuario usuario) {
        String nombre = texto(p, "nombre");
        if (nombre == null) throw new ValidacionException("¿Cómo se llama el platillo nuevo?");
        nombre = Character.toUpperCase(nombre.charAt(0)) + nombre.substring(1);
        if (nombre.length() > 100) throw new ValidacionException("El nombre es demasiado largo.");
        var categoria = categoria(texto(p, "categoria"));
        var comida = precio(numero(p, "precio_comida"));
        var desayuno = precio(numero(p, "precio_desayuno"));
        if (comida == null && desayuno == null) throw new ValidacionException("¿A qué precio? Dime el de comida, el de desayuno o los dos.");

        var nombreBuscado = PlanificadorPrecios.normalizar(nombre);
        var parecido = productos.findAllWithCategoria().stream()
                .filter(x -> PlanificadorPrecios.normalizar(x.getNombre()).equals(nombreBuscado)).findFirst();
        if (parecido.isPresent()) {
            throw new ValidacionException(parecido.get().getNombre() + " ya está en la carta (" + parecido.get().getCategoria().getNombre()
                    + "). Si quieres cambiarle el precio, dímelo así.");
        }
        var avisos = new ArrayList<String>();
        var quitado = productos.findEliminadosWithCategoria().stream()
                .filter(x -> PlanificadorPrecios.normalizar(x.getNombre()).equals(nombreBuscado)).findFirst();
        if (quitado.isPresent()) {
            nombre = quitado.get().getNombre(); // el nombre es único: se reutiliza ese registro
            avisos.add(nombre + " ya existió y estaba quitado: regresa con estos precios y esta categoría.");
        }
        var cambio = new Cambio.AltaPlatillo(nombre, categoria.getId_categorias(), categoria.getNombre(), comida, desayuno);
        return Tarjeta.propuesta(propuestas.crear(usuario.getId_usuarios(),
                "Dar de alta \"" + nombre + "\" en " + categoria.getNombre(), cambio, avisos));
    }

    String aplicar(Cambio.AltaPlatillo a, Usuario usuario) {
        var nombreBuscado = PlanificadorPrecios.normalizar(a.nombre());
        if (productos.findAllWithCategoria().stream().anyMatch(x -> PlanificadorPrecios.normalizar(x.getNombre()).equals(nombreBuscado))) {
            throw new ValidacionException(a.nombre() + " ya se dio de alta mientras tanto. No se aplicó nada.");
        }
        productoService.registrar(new DatosRegistroProducto(a.nombre(), a.comida(), a.desayuno(), true, a.idCategoria()),
                usuario, "ASISTENTE");
        return "Se dio de alta " + a.nombre() + " en " + a.categoria() + ".";
    }

    // ───────────────────────── agotar / quitar / reactivar ─────────────────────────

    Tarjeta estado(Map<String, Object> p, Usuario usuario) {
        String nombre = texto(p, "nombre");
        if (nombre == null) throw new ValidacionException("¿Qué platillo?");
        var accion = opcion(p, "accion", AccionPlatillo.class);
        var lista = accion == AccionPlatillo.REACTIVAR ? productos.findEliminadosWithCategoria() : productos.findAllWithCategoria();
        var delDia = idDelDia();
        lista = lista.stream().filter(x -> !Objects.equals(x.getCategoria().getId_categorias(), delDia)).toList();
        var encontrados = PlanificadorPrecios.buscarPorNombre(lista, Producto::getNombre, nombre);
        if (encontrados.isEmpty()) {
            throw new ValidacionException(accion == AccionPlatillo.REACTIVAR
                    ? "No encontré ningún platillo quitado que coincida con \"" + nombre + "\"."
                    : "No encontré \"" + nombre + "\" en la carta.");
        }
        if (encontrados.size() > AsistenteService.MAX_OPCIONES) {
            throw new ValidacionException("Hay " + encontrados.size() + " platillos que coinciden con \"" + nombre + "\" ("
                    + encontrados.stream().limit(8).map(Producto::getNombre).collect(Collectors.joining(", ")) + "…). Dime el nombre más completo.");
        }
        if (encontrados.size() == 1) return propuestaEstado(encontrados.get(0), accion, usuario);
        var opciones = encontrados.stream()
                .map(x -> new Tarjeta.Opcion(x.getNombre(), propuestaEstado(x, accion, usuario)))
                .filter(o -> o.propuesta().tipo() == Tarjeta.Tipo.PROPUESTA)
                .toList();
        if (opciones.isEmpty()) return propuestaEstado(encontrados.get(0), accion, usuario);
        return Tarjeta.elegir("¿Cuál " + nombre + "?", opciones);
    }

    private Tarjeta propuestaEstado(Producto x, AccionPlatillo accion, Usuario usuario) {
        boolean disponible = Boolean.TRUE.equals(x.getDisponibilidad());
        if (accion == AccionPlatillo.AGOTAR && !disponible) return Tarjeta.texto(x.getNombre() + " ya está marcado como agotado.");
        if (accion == AccionPlatillo.DISPONIBLE && disponible) return Tarjeta.texto(x.getNombre() + " ya está disponible.");
        var avisos = new ArrayList<String>();
        String titulo = switch (accion) {
            case AGOTAR -> {
                avisos.add("Las meseras dejan de verlo en el menú hasta que lo vuelvas a ofrecer.");
                yield "Marcar como agotado: " + x.getNombre();
            }
            case DISPONIBLE -> "Volver a ofrecer: " + x.getNombre();
            case QUITAR -> {
                avisos.add("Sale de la carta. Sus ventas pasadas se conservan y se puede regresar después.");
                yield "Quitar de la carta: " + x.getNombre();
            }
            case REACTIVAR -> {
                avisos.add("Regresa con sus precios de antes: comida " + Detalles.dinero(x.getPrecio_comida())
                        + ", desayuno " + Detalles.dinero(x.getPrecio_desayuno()) + ".");
                yield "Regresar a la carta: " + x.getNombre();
            }
        };
        var cambio = new Cambio.EstadoPlatillo(x.getId_productos(), x.getNombre(), x.getCategoria().getNombre(), accion);
        return Tarjeta.propuesta(propuestas.crear(usuario.getId_usuarios(), titulo, cambio, avisos));
    }

    String aplicar(Cambio.EstadoPlatillo e) {
        var x = productos.buscarParaEditar(e.idProducto())
                .orElseThrow(() -> new ValidacionException(e.nombre() + " ya no existe. No se aplicó nada."));
        boolean quitado = Boolean.TRUE.equals(x.getEliminado());
        boolean disponible = Boolean.TRUE.equals(x.getDisponibilidad());
        boolean sigueIgual = switch (e.accion()) {
            case AGOTAR -> !quitado && disponible;
            case DISPONIBLE -> !quitado && !disponible;
            case QUITAR -> !quitado;
            case REACTIVAR -> quitado;
        };
        if (!sigueIgual) throw new ValidacionException(e.nombre() + " cambió desde la vista previa. No se aplicó nada; pídelo otra vez.");
        switch (e.accion()) {
            case AGOTAR, DISPONIBLE -> x.actualizar(new DatosActualizacionProducto(null, null, null,
                    e.accion() == AccionPlatillo.DISPONIBLE, null), null);
            case QUITAR -> productoService.eliminar(x.getId_productos());
            case REACTIVAR -> x.restaurar(new DatosRegistroProducto(x.getNombre(), x.getPrecio_comida(), x.getPrecio_desayuno(),
                    true, x.getCategoria().getId_categorias()), x.getCategoria());
        }
        return switch (e.accion()) {
            case AGOTAR -> e.nombre() + " quedó como agotado.";
            case DISPONIBLE -> e.nombre() + " ya se puede pedir otra vez.";
            case QUITAR -> e.nombre() + " salió de la carta.";
            case REACTIVAR -> e.nombre() + " regresó a la carta.";
        };
    }

    // ───────────────────────── historial ─────────────────────────

    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("d MMM yyyy", Periodo.ES);

    Tarjeta historial(Map<String, Object> p, List<PlanificadorPrecios.Platillo> carta) {
        String nombre = texto(p, "nombre");
        if (nombre == null) throw new ValidacionException("¿De qué platillo?");
        var encontrados = PlanificadorPrecios.buscarPorNombre(carta, nombre);
        if (encontrados.isEmpty()) throw new ValidacionException("No encontré \"" + nombre + "\" en la carta.");
        if (encontrados.size() > 1) {
            throw new ValidacionException("¿De cuál? " + encontrados.stream().limit(8)
                    .map(PlanificadorPrecios.Platillo::nombre).collect(Collectors.joining(", ")) + ".");
        }
        var platillo = encontrados.get(0);
        var cambios = historial.listar(platillo.id()).stream()
                // Las altas registran "sin precio → precio"; también cuentan, pero sin "antes".
                .sorted(Comparator.comparing(restaurante.api.precio.DatosHistorialPrecio::fecha).reversed())
                .limit(MAX_HISTORIAL).toList();
        String titulo = "Historial de precios — " + platillo.nombre();
        if (cambios.isEmpty()) {
            String m = platillo.nombre() + " no tiene cambios de precio registrados.";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        var filas = cambios.stream().map(h -> List.of(
                h.fecha().atZoneSameInstant(ZoneId.systemDefault()).format(FECHA),
                h.campo() == CampoPrecio.COMIDA ? "comida" : "desayuno",
                (h.precioAnterior() == null ? "—" : Detalles.dinero(h.precioAnterior())) + " → " + Detalles.dinero(h.precioNuevo()),
                h.usuario())).toList();
        var ultimo = cambios.get(0);
        String voz = "El último cambio de " + platillo.nombre() + " fue el " + ultimo.fecha().format(FECHA)
                + ": " + Detalles.dinero(ultimo.precioNuevo()) + " en " + (ultimo.campo() == CampoPrecio.COMIDA ? "comida." : "desayuno.");
        return Tarjeta.reporte(titulo, null, voz, List.of(), new Tarjeta.Tabla(List.of("Fecha", "Precio", "Cambio", "Quién"), filas));
    }

    // ───────────────────────── apoyo ─────────────────────────

    private Long idDelDia() {
        return categorias.findCategoriaDelDia().map(Categoria::getId_categorias).orElse(null);
    }

    private Categoria categoria(String pedida) {
        var delDia = idDelDia();
        var validas = categorias.findAll().stream()
                .filter(c -> !Objects.equals(c.getId_categorias(), delDia))
                .sorted(Comparator.comparing(Categoria::getNombre)).toList();
        var nombres = validas.stream().map(Categoria::getNombre).toList();
        if (pedida == null) throw new ValidacionException("¿En qué categoría va? Las que hay: " + String.join(", ", nombres) + ".");
        var nombre = PlanificadorPrecios.resolverCategoria(nombres, pedida).orElseThrow(() -> new ValidacionException(
                "No conozco la categoría \"" + pedida + "\". Las que hay: " + String.join(", ", nombres) + "."));
        return validas.stream().filter(c -> c.getNombre().equals(nombre)).findFirst().orElseThrow();
    }

    /** Mismas reglas que un cambio de precio: positivo, hasta $1000 y máximo 2 decimales. */
    static BigDecimal precio(BigDecimal v) {
        if (v == null) return null;
        if (v.signum() <= 0) throw new ValidacionException("El precio tiene que ser mayor a cero.");
        if (v.compareTo(PlanificadorPrecios.MONTO_MAXIMO) > 0) throw new ValidacionException("Un precio de más de $1000 parece un error; dilo otra vez.");
        if (v.stripTrailingZeros().scale() > 2) throw new ValidacionException("El precio admite máximo 2 decimales.");
        return v.stripTrailingZeros().scale() < 0 ? v.setScale(0) : v;
    }
}
