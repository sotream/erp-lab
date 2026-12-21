package lab.erp.fleet.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Spec tenant-data-core "Messages run as the default tenant": a command never reaches another tenant's vehicle. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
class TenantMessagingTests {

    static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    @Autowired KafkaContainer kafka;

    String register(String tenant, String vin) {
        JsonNode r = RestClient.create("http://localhost:" + port).post().uri("/api/fleet/vehicles")
                .header("Authorization", "Bearer " + TestJwt.forTenant(tenant, "fleet", "fleet-manager"))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"vin\":\"%s\",\"make\":\"VW\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"1000.00\",\"mileageKm\":1}"
                        .formatted(vin))
                .retrieve().body(JsonNode.class);
        return r.get("id").asString();
    }

    JsonNode reserveAndAwaitReply(String vehicleId) throws Exception {
        String contract = UUID.randomUUID().toString();
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        c.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        c.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (var producer = new KafkaProducer<String, String>(p); var consumer = new KafkaConsumer<String, String>(c)) {
            consumer.subscribe(List.of("fleet.vehicle-events"));
            producer.send(new ProducerRecord<>("fleet.vehicle-commands", vehicleId,
                    ("{\"eventId\":\"%s\",\"type\":\"ReserveVehicle\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                            + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(UUID.randomUUID(), contract, vehicleId)))
                    .get();
            JsonNode[] reply = new JsonNode[1];
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                for (var rec : consumer.poll(Duration.ofMillis(200))) {
                    JsonNode n = JSON.readTree(rec.value());
                    if (contract.equals(n.path("contractId").asString())) reply[0] = n;
                }
                assertThat(reply[0]).isNotNull();
            });
            return reply[0];
        }
    }

    String statusOf(String tenant, String id) {
        return RestClient.create("http://localhost:" + port).get().uri("/api/fleet/vehicles/" + id)
                .header("Authorization", "Bearer " + TestJwt.forTenant(tenant, "fleet", "fleet-manager"))
                .retrieve().body(JsonNode.class).get("status").asString();
    }

    @Test
    void commandRunsAsTheDefaultTenant() throws Exception {
        String own = register("acme", "WVWZZZ1KZAW888001");
        String foreign = register("beta", "WVWZZZ1KZAW888002");

        assertThat(reserveAndAwaitReply(own).get("type").asString()).isEqualTo("VehicleReserved");
        JsonNode rejected = reserveAndAwaitReply(foreign);
        assertThat(rejected.get("type").asString()).isEqualTo("VehicleReservationRejected");
        assertThat(rejected.get("reason").asString()).isEqualTo("NOT_FOUND");
        assertThat(statusOf("beta", foreign)).isEqualTo("IN_STOCK");
    }
}
