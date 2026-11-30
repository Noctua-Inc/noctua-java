package noctua.processamento;

import noctua.bd.Mainframe;

import java.io.BufferedReader;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class LeitorLoteMedido {
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    public List<AvaliacaoAlerta> ler(BufferedReader csv, String hostname, String entrada, ZoneId fuso,
                                    List<Mainframe> limites) throws IOException {
        String primeiraLinha = csv.readLine();
        if (primeiraLinha == null) throw new IOException("Lote sem cabecalho");
        String[] colunas = primeiraLinha.replace("\uFEFF", "").split(",", -1);
        int colunaHost = indiceColuna(colunas, "HostName");
        int colunaData = indiceColuna(colunas, "Timestamp");
        if (colunaHost < 0 || colunaData < 0) throw new IOException("Lote sem HostName ou Timestamp");

        var resultados = new ArrayList<AvaliacaoAlerta>();
        for (String linha; (linha = csv.readLine()) != null;) {
            String[] campos = linha.split(",", -1);
            if (!hostname.equalsIgnoreCase(campo(campos, colunaHost))) continue;
            Instant horario;
            try {
                horario = LocalDateTime.parse(campo(campos, colunaData), DATA).atZone(fuso).toInstant();
            } catch (DateTimeParseException invalida) {
                continue;
            }
            for (Mainframe limite : limites) {
                if (!AvaliacaoAlerta.temLimites(limite)) continue;
                MetricaAlerta metrica = MetricaAlerta.valueOf(limite.getTipo());
                Double valor = percentual(campo(campos, indiceColuna(colunas, metrica.colunaCsv)));
                if (valor == null) continue;
                var desvios = new AvaliacaoAlerta.Evidencia[AvaliacaoAlerta.Direcao.values().length];
                AvaliacaoAlerta.comparar(desvios, limite, horario, valor);
                boolean normal = true;
                for (var desvio : desvios) {
                    if (desvio != null) normal = false;
                }
                resultados.add(new AvaliacaoAlerta(metrica, horario, entrada, normal, desvios));
            }
        }
        resultados.sort(Comparator.comparing(AvaliacaoAlerta::referencia));
        return resultados;
    }

    private static int indiceColuna(String[] colunas, String nome) {
        for (int i = 0; i < colunas.length; i++) {
            if (nome.equals(colunas[i].trim())) return i;
        }
        return -1;
    }

    private static String campo(String[] campos, int indice) {
        return indice >= 0 && indice < campos.length ? campos[indice].trim() : "";
    }

    private static Double percentual(String texto) {
        try {
            double valor = Double.parseDouble(texto);
            return Double.isFinite(valor) && valor >= 0 && valor <= 100 ? valor : null;
        } catch (NumberFormatException invalido) {
            return null;
        }
    }
}
