package noctua.processamento;

import noctua.Captura;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class LeitorCSV {
    private S3Client s3;
    private String bucket;

    public LeitorCSV(String bucket, S3Client s3) {
        this.bucket = bucket;
        this.s3 = s3;
    }

    private static int indice(String[] colunas, String nome) {
        for (int i = 0; i < colunas.length; i++) {
            if (nome.equalsIgnoreCase(colunas[i].trim())) {
                return i;
            }
        }
        return -1;
    }

    private static double percentual(String texto) {
        double valor = Double.parseDouble(texto.trim());
        if (!Double.isFinite(valor) || valor < 0 || valor > 100) {
            throw new NumberFormatException("Percentual fora do intervalo de 0 a 100");
        }
        return valor;
    }

    public List<Captura> lerCSV(BufferedReader leitor, String chave, String hostnamePasta) throws IOException {
        List<Captura> capturas = new ArrayList<>();

        String cabecalho = leitor.readLine();

        if (cabecalho == null) {
            throw new IOException("CSV sem cabeçalho.");
        }

        String[] colunas = cabecalho.replace("\uFEFF", "").split(",", -1);
        int colunaHost = indice(colunas, "HostName");
        int colunaCpu = indice(colunas, "Porcentagem_CPU");
        int colunaRam = indice(colunas, "Porcentagem_RAM");
        int colunaDisco = indice(colunas, "Porcentagem_Disco");
        if (colunaHost < 0 || colunaCpu < 0 || colunaRam < 0 || colunaDisco < 0) {
            throw new IOException("Cabeçalho de métricas inválido.");
        }
        int ultimaColuna = Math.max(Math.max(colunaHost, colunaCpu), Math.max(colunaRam, colunaDisco));

        String linha;
        int numeroLinha = 1;
        boolean registrosInvalidos = false;

        while ((linha = leitor.readLine()) != null) {

            numeroLinha++;

            if (linha.isBlank()) {
                continue;
            }

            String[] dados = linha.split(",", -1);

            if (dados.length <= ultimaColuna) {
                System.err.println("Linha incompleta em "
                        + chave + ":" + numeroLinha);

                registrosInvalidos = true;
                continue;
            }

            String hostname = dados[colunaHost].trim();

            if (!hostnamePasta.equalsIgnoreCase(hostname)) {
                System.err.println("Hostname diferente da pasta em "
                        + chave + ":" + numeroLinha);

                registrosInvalidos = true;
                continue;
            }

            try {
                double porcentagemCpu = percentual(dados[colunaCpu]);
                double porcentagemRam = percentual(dados[colunaRam]);
                double porcentagemDisco = percentual(dados[colunaDisco]);

                Captura captura = new Captura(
                        hostname,
                        porcentagemCpu,
                        porcentagemRam,
                        porcentagemDisco,
                        numeroLinha
                );

                capturas.add(captura);

            } catch (NumberFormatException e) {
                System.err.println("Métrica inválida em "
                        + chave + ":" + numeroLinha);

                registrosInvalidos = true;
            }
        }

        if (registrosInvalidos) {
            throw new IOException("CSV contém registros inválidos.");
        }

        return capturas;

    }

}
