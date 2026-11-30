package noctua.processamento;

import noctua.processamento.AvaliacaoAlerta.Direcao;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

public class ControleAlertas {
    private static final int TENTATIVAS = 8;
    private final Repositorio repositorio;
    private final Emissor emissor;
    private final Consumer<String> log;

    public ControleAlertas(Repositorio repositorio, Emissor emissor, Consumer<String> log) {
        this.repositorio = repositorio;
        this.emissor = emissor;
        this.log = log;
    }

    public void processar(AvaliacaoAlerta avaliacao) throws IOException, InterruptedException {
        String metrica = avaliacao.metrica().identificar();
        for (int tentativa = 0; tentativa < TENTATIVAS; tentativa++) {
            Versao anterior = repositorio.ler();
            Estado estado = new Estado(new ArrayList<>(anterior.estado().metricas()));
            EstadoMetrica atual = estado.buscar(metrica);
            if (atual != null && !avaliacao.referencia().isAfter(Instant.parse(atual.referencia()))) return;

            Desvio[] desvios = atual == null ? new Desvio[Direcao.values().length] : atual.desvios().clone();
            Desvio[] novos = new Desvio[Direcao.values().length];
            for (Direcao direcao : Direcao.values()) {
                int indice = direcao.ordinal();
                Desvio existente = desvios[indice];
                var evidencia = avaliacao.desvios()[indice];
                if (evidencia == null) {
                    if (avaliacao.cobertura() && existente != null && existente.chamado() != null) {
                        desvios[indice] = null;
                    }
                    continue;
                }
                String horario = evidencia.horario().toString();
                Desvio atualizado;
                if (existente == null) {
                    atualizado = new Desvio(UUID.randomUUID().toString(), null, horario, horario,
                            evidencia.valor(), evidencia.limite());
                    novos[indice] = atualizado;
                } else {
                    atualizado = new Desvio(existente.id(), existente.chamado(), existente.inicio(),
                            horario, evidencia.valor(), evidencia.limite());
                }
                desvios[indice] = atualizado;
            }
            estado.atualizar(new EstadoMetrica(metrica, avaliacao.referencia().toString(), avaliacao.entrada(), desvios));
            if (!repositorio.salvar(anterior, estado)) continue;

            // A escrita condicional reserva cada abertura antes de chamar o Jira.
            for (Direcao direcao : Direcao.values()) {
                Desvio novo = novos[direcao.ordinal()];
                if (novo == null) continue;
                log.accept("Abertura reservada: " + novo.id());
                String chamado;
                try {
                    chamado = emissor.abrir(avaliacao.metrica(), direcao, novo);
                    if (chamado == null || chamado.isBlank()) throw new IOException("Jira sem chave na resposta");
                } catch (IOException | InterruptedException | RuntimeException erro) {
                    log.accept("Abertura pendente para conferencia no Jira: " + novo.id());
                    if (erro instanceof InterruptedException interrompida) throw interrompida;
                    // Continue os demais desvios da mesma avaliação, mesmo com uma abertura incerta.
                    continue;
                }
                confirmar(metrica, novo.id(), chamado);
                log.accept("Chamado confirmado: " + chamado + " (" + novo.id() + ")");
            }
            return;
        }
        throw new IOException("Conflito persistente ao atualizar o controle");
    }

    private void confirmar(String metrica, String id, String chamado) throws IOException {
        for (int tentativa = 0; tentativa < TENTATIVAS; tentativa++) {
            Versao anterior = repositorio.ler();
            Estado estado = new Estado(new ArrayList<>(anterior.estado().metricas()));
            EstadoMetrica atual = estado.buscar(metrica);
            Desvio[] desvios = atual.desvios().clone();
            for (int i = 0; i < desvios.length; i++) {
                Desvio desvio = desvios[i];
                if (desvio != null && desvio.id().equals(id)) {
                    desvios[i] = new Desvio(id, chamado, desvio.inicio(), desvio.ultimaEvidencia(),
                            desvio.valor(), desvio.limite());
                }
            }
            estado.atualizar(new EstadoMetrica(metrica, atual.referencia(), atual.entrada(), desvios));
            if (repositorio.salvar(anterior, estado)) return;
        }
        throw new IOException("Chamado " + chamado + " criado, mas confirmacao pendente: " + id);
    }

    public interface Repositorio {
        Versao ler() throws IOException;
        boolean salvar(Versao anterior, Estado estado) throws IOException;
    }

    @FunctionalInterface
    public interface Emissor {
        String abrir(MetricaAlerta metrica, Direcao direcao, Desvio desvio) throws IOException, InterruptedException;
    }

    public record Versao(String etag, Estado estado) {}
    public record Estado(List<EstadoMetrica> metricas) {
        EstadoMetrica buscar(String nome) {
            for (EstadoMetrica metrica : metricas) {
                if (metrica.nome().equals(nome)) return metrica;
            }
            return null;
        }

        void atualizar(EstadoMetrica atualizada) {
            for (int i = 0; i < metricas.size(); i++) {
                if (metricas.get(i).nome().equals(atualizada.nome())) {
                    metricas.set(i, atualizada);
                    return;
                }
            }
            metricas.add(atualizada);
        }
    }

    public record EstadoMetrica(String nome, String referencia, String entrada, Desvio[] desvios) {}
    public record Desvio(String id, String chamado, String inicio, String ultimaEvidencia, double valor, double limite) {}
}
