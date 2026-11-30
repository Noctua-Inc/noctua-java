package noctua.previsao;

import com.fasterxml.jackson.databind.JsonNode;
import noctua.bd.Mainframe;
import noctua.processamento.AvaliacaoAlerta;
import noctua.processamento.MetricaAlerta;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class AnalisePreditiva {
    private static final Duration INTERVALO = Duration.ofMinutes(10);

    public List<AvaliacaoAlerta> analisar(JsonNode documento, Instant agora, String entrada,
                                         List<Mainframe> limites) {
        Instant geracao = horario(documento.path("gerado_em"));
        if (geracao == null) throw new IllegalArgumentException("Previsao sem gerado_em valido");
        Instant fim = agora.plus(Duration.ofHours(1));
        var resultados = new ArrayList<AvaliacaoAlerta>();

        for (Mainframe faixa : limites) {
            MetricaAlerta metrica = MetricaAlerta.valueOf(faixa.getTipo());
            var dados = documento.path("componentes").path(metrica.componente).path(metrica.campo);
            if (!AvaliacaoAlerta.temLimites(faixa) || !"%".equals(dados.path("unidade").asText())) continue;

            var pontos = new ArrayList<Ponto>();
            for (var ponto : dados.path("graficos").path("previsao")) {
                Instant data = horario(ponto.path("horario"));
                var valor = ponto.path("valor");
                if (data != null && data.isAfter(agora) && valor.isNumber()
                        && Double.isFinite(valor.asDouble()) && valor.asDouble() >= 0 && valor.asDouble() <= 100) {
                    pontos.add(new Ponto(data, valor.asDouble()));
                }
            }
            pontos.sort(Comparator.comparing(Ponto::horario));
            if (pontos.isEmpty() || pontos.get(0).horario().isAfter(fim)) continue;

            var desvios = new AvaliacaoAlerta.Evidencia[AvaliacaoAlerta.Direcao.values().length];
            for (int i = 0; i < pontos.size(); i++) {
                Ponto ponto = pontos.get(i);
                if (ponto.horario().isAfter(fim)) break;
                // O ultimo valor recebido vence quando o horario se repete.
                if (i + 1 < pontos.size() && ponto.horario().equals(pontos.get(i + 1).horario())) continue;
                AvaliacaoAlerta.comparar(desvios, faixa, ponto.horario(), ponto.valor());
            }
            resultados.add(new AvaliacaoAlerta(metrica, geracao, entrada, cobreJanela(pontos, agora, fim), desvios));
        }
        return resultados;
    }

    private static boolean cobreJanela(List<Ponto> pontos, Instant agora, Instant fim) {
        Instant anterior = agora;
        for (Ponto dados : pontos) {
            Instant ponto = dados.horario();
            if (Duration.between(anterior, ponto).compareTo(INTERVALO) > 0) return false;
            if (!ponto.isBefore(fim)) return true;
            anterior = ponto;
        }
        return false;
    }

    private record Ponto(Instant horario, double valor) {}

    private static Instant horario(JsonNode valor) {
        try {
            return OffsetDateTime.parse(valor.asText()).toInstant();
        } catch (DateTimeParseException invalido) {
            return null;
        }
    }
}
