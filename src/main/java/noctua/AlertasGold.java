package noctua;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

final class AlertasGold {
    private static final int MAX_TENTATIVAS = 5;
    private static final ObjectMapper JACKSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    private record Documento(ObjectNode json, String etag) {
        ArrayNode alertas() {
            return (ArrayNode) json.get("alertas");
        }
    }

    private static ArrayNode converter(List<Alerta> alertas) {
        ArrayNode registros = JACKSON.createArrayNode();
        for (Alerta alerta : alertas) {
            ObjectNode registro = registros.addObject();
            registro.put("id_alerta", alerta.getIdAlerta());
            registro.put("id", alerta.getId());
            registro.put("hostname", alerta.getHostname());
            registro.put("componente", alerta.getComponente());
            registro.put("valor", alerta.getValor());
            registro.put("limite_min", alerta.getLimiteMin());
            registro.put("limite_max", alerta.getLimiteMax());
            registro.put("data_hora", alerta.getDataHora());
            registro.put("empresa", alerta.getEmpresa());
            registro.put("prioridade", alerta.getPrioridade());
        }
        return registros;
    }

    static void atualizar(S3Client s3, String bucket, String chaveAtivos, List<Alerta> novosAlertas)
            throws IOException {
        String chaveResolvidos = chaveAtivos.substring(0, chaveAtivos.lastIndexOf('/') + 1) + "resolvidos.json";
        ArrayNode novos = converter(novosAlertas);

        for (int tentativa = 1; tentativa <= MAX_TENTATIVAS; tentativa++) {
            // Ler ativos primeiro vincula a escrita ao ETag anterior a qualquer remocao concorrente.
            Documento ativos = ler(s3, bucket, chaveAtivos, false);
            Documento resolvidos = ler(s3, bucket, chaveResolvidos, true);
            int quantidadeAnterior = ativos.alertas().size();

            for (int indice = 0; indice < novos.size(); indice++) {
                JsonNode alerta = novos.get(indice);
                String id = alerta.get("id_alerta").asText();
                if (contemId(ativos.alertas(), id) || contemId(resolvidos.alertas(), id)) {
                    continue;
                }
                // Registros antigos nao identificam a linha. Preservar a contagem original por lote.
                int legados = contarOcorrencias(ativos.alertas(), quantidadeAnterior, alerta, true)
                        + contarOcorrencias(resolvidos.alertas(), resolvidos.alertas().size(), alerta, true);
                if (legados == 0 || contarOcorrencias(novos, indice + 1, alerta, false) > legados) {
                    ativos.alertas().add(alerta);
                }
            }

            try {
                if (resolvidos.etag() == null) {
                    gravar(s3, bucket, chaveResolvidos, resolvidos);
                }
                if (ativos.etag() == null || ativos.alertas().size() != quantidadeAnterior) {
                    gravar(s3, bucket, chaveAtivos, ativos);
                }
                return;
            } catch (S3Exception e) {
                if (e.statusCode() != 409 && e.statusCode() != 412) {
                    throw e;
                }
                if (tentativa == MAX_TENTATIVAS) {
                    throw new IOException("Conflito ao gravar alertas apos " + MAX_TENTATIVAS + " tentativas.", e);
                }
            }
        }
    }

    private static Documento ler(S3Client s3, String bucket, String chave, boolean resolvidos) throws IOException {
        GetObjectRequest pedido = GetObjectRequest.builder().bucket(bucket).key(chave).build();
        try {
            ResponseBytes<GetObjectResponse> objeto = s3.getObjectAsBytes(pedido);
            String etag = objeto.response().eTag();
            if (etag == null || etag.isBlank()) {
                throw new IOException("ETag ausente para " + chave);
            }
            return new Documento(lerDocumento(objeto.asByteArray(), resolvidos), etag);
        } catch (S3Exception e) {
            if (e.statusCode() != 404) {
                throw e;
            }
            ObjectNode documento = JACKSON.createObjectNode();
            documento.putArray("alertas");
            return new Documento(documento, null);
        }
    }

    private static boolean contemId(ArrayNode alertas, String id) {
        for (JsonNode alerta : alertas) {
            if (id.equals(alerta.path("id_alerta").asText())) {
                return true;
            }
        }
        return false;
    }

    private static void gravar(S3Client s3, String bucket, String chave, Documento documento) throws IOException {
        String etag = documento.etag();
        AwsRequestOverrideConfiguration.Builder condicao = AwsRequestOverrideConfiguration.builder();
        if (etag == null) {
            condicao.putHeader("If-None-Match", "*");
        } else {
            condicao.putHeader("If-Match", etag);
        }
        PutObjectRequest escrita = PutObjectRequest.builder()
                .bucket(bucket)
                .key(chave)
                .contentType("application/json")
                .overrideConfiguration(condicao.build())
                .build();
        byte[] json = JACKSON.writeValueAsBytes(documento.json());
        s3.putObject(escrita, RequestBody.fromBytes(json));
    }

    private static int contarOcorrencias(ArrayNode alertas, int limite, JsonNode procurado, boolean somenteLegados) {
        int ocorrencias = 0;
        for (int indice = 0; indice < limite; indice++) {
            JsonNode alerta = alertas.get(indice);
            if (somenteLegados && alerta.has("id_alerta")) {
                continue;
            }
            if (alerta.get("id").asText().equals(procurado.get("id").asText())
                    && alerta.get("hostname").equals(procurado.get("hostname"))
                    && alerta.get("componente").equals(procurado.get("componente"))
                    && alerta.get("valor").decimalValue().compareTo(procurado.get("valor").decimalValue()) == 0
                    && alerta.get("limite_min").decimalValue().compareTo(procurado.get("limite_min").decimalValue()) == 0
                    && alerta.get("limite_max").decimalValue().compareTo(procurado.get("limite_max").decimalValue()) == 0
                    && alerta.get("data_hora").equals(procurado.get("data_hora"))) {
                ocorrencias++;
            }
        }
        return ocorrencias;
    }

    private static ObjectNode lerDocumento(byte[] json, boolean resolvidos) throws IOException {
        JsonNode documento = JACKSON.readTree(json);
        if (documento == null || !documento.isObject() || documento.size() != 1
                || !documento.path("alertas").isArray()) {
            throw new IOException("JSON existente inválido. Esperado um objeto com o array alertas.");
        }
        for (JsonNode alerta : documento.get("alertas")) {
            if (!alerta.isObject()
                    || (!alerta.path("id").isTextual() && !alerta.path("id").isIntegralNumber())
                    || !alerta.path("hostname").isTextual()
                    || !alerta.path("componente").isTextual()
                    || !alerta.path("valor").isNumber()
                    || !alerta.path("limite_min").isNumber()
                    || !alerta.path("limite_max").isNumber()
                    || !alerta.path("data_hora").isTextual()
                    || !alerta.path("empresa").isTextual()
                    || (alerta.has("id_alerta") && (!alerta.path("id_alerta").isTextual()
                    || alerta.path("id_alerta").asText().isBlank()))
                    || (alerta.has("prioridade") && !alerta.path("prioridade").isTextual())
                    || (resolvidos && (!alerta.path("data_resolucao").isTextual()
                    || !alerta.path("id_usuario_resolucao").isIntegralNumber()))) {
                throw new IOException("JSON existente inválido. Um alerta não corresponde à estrutura esperada.");
            }
            try {
                OffsetDateTime.parse(alerta.get("data_hora").asText());
                if (resolvidos) {
                    OffsetDateTime.parse(alerta.get("data_resolucao").asText());
                }
            } catch (DateTimeParseException e) {
                throw new IOException("JSON existente inválido. Campo data_hora sem data e fuso válidos.", e);
            }
        }
        return (ObjectNode) documento;
    }
}
