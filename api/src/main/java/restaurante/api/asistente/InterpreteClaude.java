package restaurante.api.asistente;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Implementación real: una sola llamada a Claude por frase, sin bucle de agente.
 * El modelo responde con llamadas a herramientas; aquí solo se leen, no se
 * ejecutan (eso lo hace {@link AsistenteService}).
 */
public class InterpreteClaude implements InterpreteIA {

    private final AnthropicClient cliente;
    private final String modelo;
    private final List<Tool> herramientas;
    private final List<Tool> herramientasSinDev;

    public InterpreteClaude(AnthropicClient cliente, String modelo) {
        this.cliente = cliente;
        this.modelo = modelo;
        this.herramientas = HerramientasAsistente.para(true).stream().map(InterpreteClaude::aTool).toList();
        this.herramientasSinDev = HerramientasAsistente.para(false).stream().map(InterpreteClaude::aTool).toList();
    }

    /**
     * Solo las herramientas que PROPONEN cambios van en modo estricto: la API
     * acepta como máximo 16 parámetros que admiten null entre todos los esquemas
     * estrictos, y con los reportes ya pasábamos de 40. En las consultas los
     * opcionales simplemente se omiten (sin "null" en el tipo). De todos modos el
     * backend valida cada valor que llega (ver Parametros), sea estricta o no.
     */
    static Tool aTool(HerramientasAsistente.Definicion d) {
        boolean estricta = d.estricta();
        var propiedades = Tool.InputSchema.Properties.builder();
        var requeridos = new java.util.ArrayList<String>();
        d.propiedades().forEach((nombre, esquema) -> {
            @SuppressWarnings("unchecked")
            var campo = (Map<String, Object>) esquema;
            boolean opcional = campo.get("type") instanceof List<?> tipos && tipos.contains("null");
            if (!estricta && opcional) {
                var sinNulo = new java.util.LinkedHashMap<>(campo);
                sinNulo.put("type", ((List<?>) campo.get("type")).stream().filter(t -> !"null".equals(t)).findFirst().orElseThrow());
                sinNulo.put("description", ((String) campo.get("description")).replace(" Nulo si no lo mencionó.", " Omítelo si no lo mencionó.")
                        .replaceAll(" Nulo[^.]*\\.", " Omítelo si no aplica."));
                propiedades.putAdditionalProperty(nombre, JsonValue.from(sinNulo));
            } else {
                propiedades.putAdditionalProperty(nombre, JsonValue.from(campo));
                requeridos.add(nombre);
            }
        });
        return Tool.builder()
                .name(d.nombre())
                .description(d.descripcion())
                .strict(estricta)
                .inputSchema(Tool.InputSchema.builder()
                        .properties(propiedades.build())
                        .required(requeridos)
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build())
                .build();
    }

    @Override
    public Interpretacion interpretar(String texto, List<Turno> historial, List<String> categorias, boolean dev) {
        var params = MessageCreateParams.builder()
                .model(modelo)
                .maxTokens(4096L)
                .system(HerramientasAsistente.instrucciones(categorias))
                // Esfuerzo bajo: la tarea es traducir una frase corta, no razonar a fondo.
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                .addUserMessage(HerramientasAsistente.mensajeConContexto(texto, historial, java.time.LocalDate.now()));
        (dev ? herramientas : herramientasSinDev).forEach(t -> params.addTool(ToolUnion.ofTool(t)));

        Message respuesta = cliente.messages().create(params.build());

        var uso = respuesta.usage();
        if (respuesta.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
            return new Interpretacion(List.of(), "No puedo ayudar con eso.", uso.inputTokens(), uso.outputTokens());
        }
        var acciones = new ArrayList<Accion>();
        var textos = new ArrayList<String>();
        for (ContentBlock bloque : respuesta.content()) {
            bloque.toolUse().ifPresent(t -> acciones.add(new Accion(t.name(), aMapa(t._input()))));
            bloque.text().ifPresent(t -> textos.add(t.text()));
        }
        String textoFinal = textos.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.joining("\n"));
        return new Interpretacion(acciones, textoFinal, uso.inputTokens(), uso.outputTokens());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> aMapa(JsonValue entrada) {
        Map<String, Object> mapa = entrada.convert(Map.class);
        return mapa == null ? Map.of() : mapa;
    }
}
