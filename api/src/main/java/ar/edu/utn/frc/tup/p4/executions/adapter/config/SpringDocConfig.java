package ar.edu.utn.frc.tup.p4.executions.adapter.config;

import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventsTopology;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.DateTimeSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.NumberSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Spring Doc configuration class.
 */
@Configuration
public class SpringDocConfig {

    /**
     * Reference to the platform envelope schema in OpenAPI components (issue #122).
     */
    private static final String PLATFORM_ENVELOPE_SCHEMA_REF = "#/components/schemas/ExecutionCompletedPlatformEnvelope";

    /**
     * Reference to the envelope payload schema in OpenAPI components.
     */
    private static final String PLATFORM_ENVELOPE_DATA_SCHEMA_REF = "#/components/schemas/ExecutionCompletedData";

    /**
     * The app URL mapped from application config.
     */
    @Value("${app.url}") private String url;

    /**
     * The developer name mapped from application config.
     */
    @Value("${app.dev-name}") private String devName;

    /**
     * The developer email mapped from application config.
     */
    @Value("${app.dev-email}") private String devEmail;

    /**
     * The open api bean.
     * @param appName the name of this app to be added in Open API
     * @param appDescription the description to be added in Open API
     * @param appVersion the version to be added in Open API
     * @return the open api configuration.
     */
    @Bean
    public OpenAPI openApi(@Value("${app.name}") String appName,
                            @Value("${app.desc}") String appDescription,
                            @Value("${app.version}") String appVersion) {
        Info info = new Info()
                .title(appName)
                .version(appVersion)
                .description(appDescription)
                .contact(
                        new Contact()
                                .name(devName)
                                .email(devEmail));

        Server server = new Server()
                .url(url)
                .description(appDescription);

        Components components = new Components();
        components.addSchemas("ExecutionCompletedData", createExecutionCompletedDataSchema());
        components.addSchemas("ExecutionCompletedPlatformEnvelope", createExecutionCompletedPlatformEnvelopeSchema());

        return new OpenAPI()
                .components(components)
                .info(info)
                .addServersItem(server)
                .addWebhooks("executionCompleted", createExecutionCompletedWebhook());
    }

    /**
     * The Model Resolver bean.
     * @param objectMapper The object mapper
     * @return the modelResolver to use in Open API
     */
    @Bean
    public ModelResolver modelResolver(ObjectMapper objectMapper) {
        return new ModelResolver(objectMapper);
    }

    /**
     * Creates the webhook definition for ExecutionCompleted event.
     * @return the webhook PathItem definition
     */
    private PathItem createExecutionCompletedWebhook() {
        Operation postOperation = new Operation()
                .summary("Evento ExecutionCompleted emitido en el bus de eventos de la plataforma (Kafka)")
                .description("Notificación asíncrona enviada a través de Kafka (topic " + PlatformEventsTopology.DEFAULT_TOPIC
                        + ") cuando una ejecución alcanza un estado terminal. Transporta únicamente el estado y "
                        + "metadatos básicos en el sobre de plataforma de seis campos (SkillHub contratos-kafka v3, "
                        + "issue #122; CA1, CA2), con execution_id como clave del mensaje Kafka para ordenamiento "
                        + "determinístico. T05 utiliza este evento como disparador para consultar el endpoint de "
                        + "ejecuciones (GET .../executions/{id}, bajo el prefijo privado de la API) y obtener la "
                        + "salida cruda completa (Claim-Check pattern).")
                .requestBody(new RequestBody()
                        .required(true)
                        .content(new Content().addMediaType("application/json",
                                new MediaType().schema(new Schema<>().$ref(PLATFORM_ENVELOPE_SCHEMA_REF)))))
                .responses(new ApiResponses().addApiResponse("200",
                        new ApiResponse().description("Evento recibido y procesado por los consumidores (ej. T05).")));

        PathItem pathItem = new PathItem();
        pathItem.setPost(postOperation);
        return pathItem;
    }

    /**
     * Creates the schema for the platform envelope (issue #122).
     * @return the platform envelope schema definition
     */
    private Schema<?> createExecutionCompletedPlatformEnvelopeSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.description("Sobre de plataforma de seis campos (SkillHub contratos-kafka v3, issue #122) "
                + "para la emisión de eventos ExecutionCompleted en Kafka.");
        schema.addRequiredItem("event_id");
        schema.addRequiredItem("event_type");
        schema.addRequiredItem("event_version");
        schema.addRequiredItem("timestamp");
        schema.addRequiredItem("producer");
        schema.addRequiredItem("payload");

        schema.addProperty("event_id", new StringSchema().description(
                "Identificador único del evento origen (UUID v4); un reintento de la misma fila de outbox "
                        + "conserva el mismo event_id."));
        schema.addProperty("event_type", new StringSchema()._const("EXECUTION_COMPLETED"));
        schema.addProperty("event_version", new IntegerSchema()._const(1));
        schema.addProperty("timestamp", new DateTimeSchema().description("Marca temporal UTC de emisión (ISO-8601)."));
        schema.addProperty("producer", new StringSchema()
                .description("Identificador del servicio productor (app.kafka.producer-id).")
                .example("tema-06-sandbox-service"));
        schema.addProperty("payload", new Schema<>().$ref(PLATFORM_ENVELOPE_DATA_SCHEMA_REF));

        return schema;
    }

    /**
     * Creates the schema for ExecutionCompletedData payload.
     * @return the event payload schema definition
     */
    private Schema<?> createExecutionCompletedDataSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.description("Datos específicos del evento ExecutionCompleted (sin reportes pesados, CA2).");
        schema.addRequiredItem("execution_id");
        schema.addRequiredItem("idempotency_key");
        schema.addRequiredItem("student_id");
        schema.addRequiredItem("course_id");
        schema.addRequiredItem("status");

        schema.addProperty("execution_id", new StringSchema()
                .description("Identificador único de la ejecución (UUID canónico, clave Kafka)."));
        schema.addProperty("idempotency_key", new StringSchema()
                .description("Clave de idempotencia del envío original (header Idempotency-Key)."));
        schema.addProperty("student_id", new StringSchema()
                .description("Identificador del alumno que realizó la entrega."));
        schema.addProperty("course_id", new StringSchema()
                .description("Identificador del curso asociado a la entrega."));

        StringSchema statusSchema = new StringSchema();
        statusSchema.setEnum(List.of("COMPLETED", "TIMEOUT", "MEMORY_LIMIT", "INTERNAL_ERROR"));
        statusSchema.description("Estado terminal alcanzado por la ejecución.");
        schema.addProperty("status", statusSchema);

        StringSchema profileIdSchema = new StringSchema();
        profileIdSchema.description(
                "Identificador del perfil de ejecución configurado (informativo, no normativo; "
                        + "los valores son los del catálogo de perfiles del servicio).");
        profileIdSchema.example("java21-junit");
        schema.addProperty("profile_id", profileIdSchema);

        schema.addProperty("finished_at", new DateTimeSchema()
                .description("Marca temporal UTC (ISO-8601) de conclusión de la ejecución."));

        schema.addProperty("attempt_id", new StringSchema().description(
                "Intento de G05 al que corresponde la corrección. Solo en el camino repo + sha; viaja con sha."));
        schema.addProperty("sha", new StringSchema().pattern("^[0-9a-f]{40}$").description(
                "Commit corregido del código del alumno (no el de los tests). Solo en el camino repo + sha; "
                        + "viaja con attempt_id."));
        ObjectSchema scoreSchema = new ObjectSchema();
        scoreSchema.description("Puntaje de los tests (hasta 2 decimales, earned nunca supera max). Solo en el "
                + "camino repo + sha y puede faltar: una falla de infraestructura no tiene puntaje.");
        scoreSchema.addRequiredItem("earned");
        scoreSchema.addRequiredItem("max");
        scoreSchema.addProperty("earned", new NumberSchema().description("Puntos obtenidos, entre 0 y max."));
        scoreSchema.addProperty("max", new NumberSchema().description("Puntos posibles, mayor que 0."));
        schema.addProperty("score", scoreSchema);

        return schema;
    }
}
