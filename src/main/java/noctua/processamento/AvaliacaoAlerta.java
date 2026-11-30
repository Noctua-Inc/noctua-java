package noctua.processamento;

import noctua.bd.Mainframe;

import java.time.Instant;

public record AvaliacaoAlerta(MetricaAlerta metrica, Instant referencia, String entrada,
                              boolean cobertura, Evidencia[] desvios) {
    public enum Direcao { ACIMA, ABAIXO }

    public record Evidencia(Instant horario, double valor, double limite) {}

    public static void comparar(Evidencia[] desvios, Mainframe limites, Instant horario, double valor) {
        Double maximo = limites.getPicoMax();
        Double minimo = limites.getPicoMin();
        if (maximo != null && valor > maximo) registrar(desvios, Direcao.ACIMA, horario, valor, maximo);
        if (minimo != null && valor < minimo) registrar(desvios, Direcao.ABAIXO, horario, valor, minimo);
    }

    private static void registrar(Evidencia[] desvios, Direcao direcao,
                                  Instant horario, double valor, double limite) {
        var anterior = desvios[direcao.ordinal()];
        if (anterior == null || horario.isBefore(anterior.horario())) {
            desvios[direcao.ordinal()] = new Evidencia(horario, valor, limite);
        }
    }

    public static boolean temLimites(Mainframe limites) {
        return limites.getPicoMin() != null || limites.getPicoMax() != null;
    }
}
