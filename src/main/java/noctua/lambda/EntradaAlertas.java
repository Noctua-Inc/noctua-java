package noctua.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestStreamHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import noctua.bd.ConsultaLimitesAlertas;
import noctua.jira.config.Jira;
import noctua.previsao.AnalisePreditiva;
import noctua.processamento.ControleAlertas;
import noctua.processamento.LeitorLoteMedido;
import noctua.s3.ControleAlertasS3;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;

public class EntradaAlertas implements RequestStreamHandler {
    @Override
    public void handleRequest(InputStream entrada, OutputStream saida, Context contexto) throws IOException {
        var evento = new ObjectMapper().readTree(entrada);
        if (evento == null) return;
        boolean falhou = false;
        for (var registro : evento.path("Records")) {
            if (!registro.path("eventName").asText().startsWith("ObjectCreated:")) continue;
            var s3 = registro.path("s3");
            var objeto = s3.path("object");
            String chave = URLDecoder.decode(objeto.path("key").asText(), StandardCharsets.UTF_8);
            Tipo tipo = tipo(chave);
            if (tipo == null) continue;
            try {
                processar(s3.path("bucket").path("name").asText(), chave, tipo,
                        objeto.path("versionId").asText(null), objeto.path("eTag").asText(null),
                        contexto);
            } catch (InterruptedException erro) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Processamento interrompido.", erro);
            } catch (IOException | RuntimeException erro) {
                contexto.getLogger().log("Falha processando " + chave + ": " + erro.getMessage() + "\n");
                falhou = true;
            }
        }
        if (falhou) throw new IllegalStateException("Uma ou mais entradas falharam. Consulte o log.");
    }

    private void processar(String bucket, String chave, Tipo tipo, String versao, String etag, Context contexto)
            throws IOException, InterruptedException {
        String[] partes = chave.split("/");
        String empresa = partes[0];
        String hostname = partes[2];
        var consulta = ConsultaLimitesAlertas.conectar(obrigatoria("DB_HOST"), configuracao("DB_PORT", "3306"),
                configuracao("DB_NAME", "noctua_bd"), obrigatoria("DB_USER"), obrigatoria("DB_PASSWORD"));
        var limites = consulta.buscar(empresa, hostname);
        if (limites.isEmpty()) {
            contexto.getLogger().log("Sem limites cadastrados para " + empresa + "/" + hostname + "\n");
            return;
        }
        var json = new ObjectMapper();
        var pedido = GetObjectRequest.builder().bucket(bucket).key(chave);
        if (versao != null && !versao.isBlank()) pedido.versionId(versao);
        if (etag != null && !etag.isBlank()) pedido.ifMatch(etag.startsWith("\"") ? etag : "\"" + etag + "\"");

        try (var s3 = S3Client.create()) {
            var caminhoControle = empresa + "/04-controle/" + hostname + "/jira/" + tipo.arquivo;
            var jira = new Jira(obrigatoria("JIRA_BASE_URL").replaceAll("/+$", ""),
                    obrigatoria("JIRA_EMAIL"), obrigatoria("JIRA_API_TOKEN"));
            var controle = new ControleAlertas(new ControleAlertasS3(s3, bucket, caminhoControle),
                    (metrica, direcao, desvio) -> {
                        String resumo = String.format(Locale.ROOT, "[%s] %s/%s %s %s em %s: %.2f%% (limite %.2f%%)",
                                tipo.nome, empresa, hostname, metrica.identificar(), direcao, desvio.inicio(),
                                desvio.valor(), desvio.limite());
                        String identificador = " [noctua-" + desvio.id() + "]";
                        resumo = resumo.substring(0, Math.min(resumo.length(), 255 - identificador.length()))
                                + identificador;
                        String resposta = jira.createIssue(configuracao("JIRA_PROJECT_KEY", "SUP"), resumo,
                                configuracao("JIRA_ISSUE_TYPE", "Tarefa"));
                        return json.readTree(resposta).path("key").asText();
                    }, mensagem -> contexto.getLogger().log(mensagem + "\n"));

            try (var objeto = s3.getObject(pedido.build())) {
                String entrada = chave + "#" + objeto.response().eTag();
                var avaliacoes = tipo == Tipo.MEDIDO
                        ? new LeitorLoteMedido().ler(new BufferedReader(new InputStreamReader(objeto,
                                StandardCharsets.UTF_8)), hostname, entrada,
                                ZoneId.of(configuracao("CSV_TIME_ZONE", "America/Sao_Paulo")), limites)
                        : new AnalisePreditiva().analisar(json.readTree(objeto), Instant.now(), entrada, limites);
                for (var avaliacao : avaliacoes) controle.processar(avaliacao);
            } catch (S3Exception erro) {
                if (erro.statusCode() != 412) throw erro;
                contexto.getLogger().log("Objeto do evento foi substituido: " + chave + "\n");
            }
        }
    }

    static Tipo tipo(String chave) {
        String[] partes = chave.split("/", -1);
        if (partes.length != 4 || partes[0].isBlank() || partes[2].isBlank()) return null;
        if ("03-gold".equals(partes[1]) && "previsoes.json".equals(partes[3]) && !"previsoes".equals(partes[2])) {
            return Tipo.PREDITIVO;
        }
        String prefixo = partes[2] + "_";
        if ("02-silver".equals(partes[1]) && partes[3].startsWith(prefixo)
                && partes[3].substring(prefixo.length()).matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}\\.csv")) {
            return Tipo.MEDIDO;
        }
        return null;
    }

    private static String obrigatoria(String nome) {
        String valor = configuracao(nome, "");
        if (valor.isBlank()) throw new IllegalStateException("Variavel ausente: " + nome);
        return valor;
    }

    private static String configuracao(String nome, String padrao) {
        String valor = System.getenv(nome);
        return valor == null || valor.isBlank() ? padrao : valor;
    }

    enum Tipo {
        MEDIDO("Medido", "medidos.json"), PREDITIVO("Preditivo", "preditivos.json");

        final String nome;
        final String arquivo;

        Tipo(String nome, String arquivo) {
            this.nome = nome;
            this.arquivo = arquivo;
        }
    }
}
