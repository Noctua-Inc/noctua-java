package noctua;

import io.github.cdimascio.dotenv.Dotenv;

import noctua.bd.DBConnectionProvider;
import noctua.bd.Mainframe;
import noctua.jira.config.Jira;
import noctua.s3.S3Provider;
import noctua.processamento.LeitorCSV;
import noctua.processamento.AnalisadorMetricas;

import org.springframework.jdbc.core.JdbcTemplate;

import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class Main {

    public static void main(String[] args) {

        Dotenv dotenv = Dotenv.load();

        String baseUrl = dotenv.get("JIRA_BASE_URL");
        String email = dotenv.get("JIRA_EMAIL");
        String apiToken = dotenv.get("JIRA_API_TOKEN");

        String bucketName = dotenv.get("BUCKET_NAME", "bucket-raw-rnaleto");
        System.out.println("Bucket S3: " + bucketName);
        System.out.println("Envio ao Jira ativado.");
        System.out.println("Consultando empresas e limites no MySQL...");

        DBConnectionProvider dbConnectionProvider = new DBConnectionProvider();
        JdbcTemplate conexao = dbConnectionProvider.getConnection();
        List<Mainframe> mainframes;
        List<Empresa> empresas;

        try {
            empresas = conexao.query(
                    "SELECT id_empresa, razao_social FROM empresa",
                    (linha, numLinha) -> {
                        int id = linha.getInt("id_empresa");
                        String razao_social = linha.getString("razao_social");
                        String pasta = razao_social.toLowerCase().replace(" ", "_");

                        return new Empresa(id, pasta, razao_social);
                    });

            mainframes = conexao.query(
                    "SELECT" +
                            "    m.id_mainframe," +
                            "    m.fk_empresa," +
                            "    m.hostname," +
                            "    c.id_componente," +
                            "    c.tipo," +
                            "    CASE " +
                            "        WHEN c.tipo = 'CPU' THEN p.cpu_pct_min " +
                            "        WHEN c.tipo = 'RAM' THEN p.ram_pct_min " +
                            "        WHEN c.tipo = 'SWAP' THEN p.swap_pct_min " +
                            "        WHEN c.tipo = 'DISCO' THEN p.disco_pct_min " +
                            "    END AS pico_min, " +
                            "    CASE " +
                            "        WHEN c.tipo = 'CPU' THEN p.cpu_pct_max " +
                            "        WHEN c.tipo = 'RAM' THEN p.ram_pct_max " +
                            "        WHEN c.tipo = 'SWAP' THEN p.swap_pct_max " +
                            "        WHEN c.tipo = 'DISCO' THEN p.disco_pct_max " +
                            "    END AS pico_max " +
                            "FROM mainframe m " +
                            "JOIN parametro p ON p.id_mainframe = m.id_mainframe " +
                            "JOIN componente c ON c.id_componente = p.id_componente " +
                            "WHERE c.tipo IN ('CPU', 'RAM', 'SWAP', 'DISCO');",

                    (linha, numLinha) -> {
                        int idMainframe = linha.getInt("id_mainframe");
                        int idEmpresa = linha.getInt("fk_empresa");
                        String hostname = linha.getString("hostname");
                        int idComponente = linha.getInt("id_componente");
                        String tipo = linha.getString("tipo");
                        double picoMin = linha.getDouble("pico_min");
                        double picoMax = linha.getDouble("pico_max");

                        return new Mainframe(
                                idMainframe,
                                idEmpresa,
                                hostname,
                                idComponente,
                                tipo,
                                picoMin,
                                picoMax
                        );
                    }
            );
        } catch (Exception e) {
            System.err.println(
                    "Erro ao consultar mainframes: " + e.getMessage()
            );
            return;
        }


        Jira jira = new Jira(baseUrl, email, apiToken);

        System.out.println("MySQL: " + empresas.size() + " pasta(s) de empresa e "
                + mainframes.size() + " registro(s) de parâmetros carregados.");

        int lotesConcluidos = 0;
        int totalAlertas = 0;

        try (S3Client s3Client = new S3Provider().getS3Client()) {
            for (Empresa empresa : empresas) {
                if (empresa.getId() == 0 || empresa.isPastaAmbigua()) {
                    System.err.println("Pasta Silver ambígua para a empresa: " + empresa.getPasta());
                    continue;
                }
                String prefixo = empresa.getPasta() + "/02-silver/";
                System.out.println("Consultando prefixo Silver: " + prefixo);
                int lotesEncontrados = 0;
                ListObjectsV2Request requisicao = ListObjectsV2Request.builder()
                        .bucket(bucketName).prefix(prefixo).build();

                for (S3Object objeto : s3Client.listObjectsV2Paginator(requisicao).contents()) {
                    String chave = objeto.key();
                    String hostname = hostnameDoLote(prefixo, chave);
                    if (hostname == null) {
                        continue;
                    }
                    lotesEncontrados++;
                    int quantidadeAlertas = processarLote(s3Client, jira, bucketName, empresa,
                            chave, hostname, mainframes);
                    if (quantidadeAlertas >= 0) {
                        lotesConcluidos++;
                        totalAlertas += quantidadeAlertas;
                    }
                }
                System.out.println("Lotes de métricas encontrados em " + prefixo + ": " + lotesEncontrados);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("Envio ao Jira interrompido.");
            return;
        } catch (SdkException e) {
            throw new IllegalStateException("Erro ao consultar a Silver no bucket " + bucketName, e);
        }
        System.out.println("\nProcessamento finalizado. Lotes lidos: " + lotesConcluidos + " | Alertas: " + totalAlertas);
    }

    private static int processarLote(S3Client s3, Jira jira, String bucket, Empresa empresa, String chave,
                                   String hostname, List<Mainframe> mainframes)
            throws InterruptedException {
        String nome = chave.substring(chave.lastIndexOf('/') + 1, chave.length() - ".csv".length());
        String marcador = empresa.getPasta() + "/04-controle/" + hostname + "/" + nome + ".concluido";
        if (marcadorExiste(s3, bucket, marcador)) {
            System.out.println("Lote já processado: " + chave);
            return -1;
        }

        System.out.println("Processando arquivo: " + chave);
        GetObjectRequest download = GetObjectRequest.builder().bucket(bucket).key(chave).build();
        List<Alerta> alertas;

        try (BufferedReader leitor = new BufferedReader(new InputStreamReader(
                s3.getObject(download), StandardCharsets.UTF_8))) {

            List<Captura> capturas = new LeitorCSV(bucket, s3).lerCSV(leitor, chave, hostname);
            alertas = new AnalisadorMetricas().analisarCapturas(capturas, mainframes, empresa, chave);

        } catch (IOException e) {
            System.err.println("Erro ao processar " + chave + ": " + e.getMessage());
            return -1;
        }

        String chaveGold = empresa.getPasta() + "/03-gold/alertas.json";
        try {
            AlertasGold.atualizar(s3, bucket, chaveGold, alertas);
        } catch (IOException | SdkException e) {
            System.err.println("Erro ao atualizar s3://" + bucket + "/" + chaveGold + ": " + e.getMessage());
            return -1;
        }

        System.out.println("\n===== ALERTAS ENCONTRADOS =====");
        if (alertas.isEmpty()) {
            System.out.println("Nenhum alerta encontrado neste arquivo.");
        }
        for (Alerta alerta : alertas) {
            System.out.println(alerta.getMensagem());
            try {
                String resposta = jira.createIssue("SUP", alerta.getMensagem(), "Tarefa");
                System.out.println("Chamado criado no Jira: " + resposta);
            } catch (IOException | RuntimeException e) {
                System.err.println("Erro ao criar chamado para " + chave + ": " + e.getMessage());
                return -1;
            }
        }

        PutObjectRequest pedido = PutObjectRequest.builder().bucket(bucket).key(marcador).build();
        s3.putObject(pedido, RequestBody.empty());
        System.out.println("Marcador gravado: " + marcador);
        return alertas.size();
    }

    private static boolean marcadorExiste(S3Client s3, String bucket, String marcador) {
        HeadObjectRequest pedido = HeadObjectRequest.builder().bucket(bucket).key(marcador).build();
        try {
            s3.headObject(pedido);
            return true;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    static String hostnameDoLote(String prefixo, String chave) {
        if (!chave.startsWith(prefixo)) {
            return null;
        }
        String caminhoLote = chave.substring(prefixo.length());
        String[] partes = caminhoLote.split("/", -1);
        if (partes.length != 2 || partes[0].isBlank()) {
            return null;
        }
        String hostname = partes[0];
        String inicioLote = hostname + "_";
        if (partes[1].startsWith(inicioLote)
                && partes[1].substring(inicioLote.length()).matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}\\.csv")) {
            return hostname;
        }
        return null;
    }

}
