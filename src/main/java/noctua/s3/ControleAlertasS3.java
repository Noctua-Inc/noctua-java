package noctua.s3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import noctua.processamento.AvaliacaoAlerta.Direcao;
import noctua.processamento.ControleAlertas.Desvio;
import noctua.processamento.ControleAlertas.Estado;
import noctua.processamento.ControleAlertas.EstadoMetrica;
import noctua.processamento.ControleAlertas.Repositorio;
import noctua.processamento.ControleAlertas.Versao;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.util.ArrayList;

public class ControleAlertasS3 implements Repositorio {
    private final S3Client s3;
    private final String bucket;
    private final String chave;
    private final ObjectMapper json = new ObjectMapper();

    public ControleAlertasS3(S3Client s3, String bucket, String chave) {
        this.s3 = s3;
        this.bucket = bucket;
        this.chave = chave;
    }

    @Override
    public Versao ler() throws IOException {
        try (var objeto = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(chave).build())) {
            return new Versao(objeto.response().eTag(), lerEstado(json.readTree(objeto)));
        } catch (S3Exception erro) {
            if (erro.statusCode() != 404) throw erro;
            return new Versao(null, new Estado(new ArrayList<>()));
        }
    }

    Estado lerEstado(JsonNode documento) throws IOException {
        JsonNode metricas = documento.path("metricas");
        if (!metricas.isObject()) throw new IOException("Controle sem objeto metricas");

        var estados = new ArrayList<EstadoMetrica>();
        for (var nomes = metricas.fieldNames(); nomes.hasNext();) {
            String nome = nomes.next();
            JsonNode metrica = metricas.path(nome);
            Desvio[] desvios = new Desvio[Direcao.values().length];
            for (Direcao direcao : Direcao.values()) {
                JsonNode desvio = metrica.path("desvios").get(direcao.name());
                if (desvio != null && !desvio.isNull()) {
                    desvios[direcao.ordinal()] = json.treeToValue(desvio, Desvio.class);
                }
            }
            estados.add(new EstadoMetrica(nome, metrica.path("referencia").asText(null),
                    metrica.path("entrada").asText(null), desvios));
        }
        return new Estado(estados);
    }

    ObjectNode gerarJson(Estado estado) {
        ObjectNode documento = json.createObjectNode();
        ObjectNode metricas = documento.putObject("metricas");
        for (EstadoMetrica metrica : estado.metricas()) {
            ObjectNode dados = metricas.putObject(metrica.nome());
            dados.put("referencia", metrica.referencia());
            dados.put("entrada", metrica.entrada());
            ObjectNode desvios = dados.putObject("desvios");
            for (Direcao direcao : Direcao.values()) {
                Desvio desvio = metrica.desvios()[direcao.ordinal()];
                if (desvio != null) desvios.set(direcao.name(), json.valueToTree(desvio));
            }
        }
        return documento;
    }

    @Override
    public boolean salvar(Versao anterior, Estado estado) throws IOException {
        var pedido = PutObjectRequest.builder().bucket(bucket).key(chave).contentType("application/json")
                .overrideConfiguration(config -> {
                    if (anterior.etag() == null) config.putHeader("If-None-Match", "*");
                    else config.putHeader("If-Match", anterior.etag());
                }).build();
        try {
            s3.putObject(pedido, RequestBody.fromBytes(json.writeValueAsBytes(gerarJson(estado))));
            return true;
        } catch (S3Exception erro) {
            if (erro.statusCode() == 409 || erro.statusCode() == 412) return false;
            throw erro;
        }
    }
}
