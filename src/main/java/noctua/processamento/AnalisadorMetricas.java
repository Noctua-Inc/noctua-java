package noctua.processamento;

import noctua.Alerta;
import noctua.Empresa;
import noctua.Captura;
import noctua.bd.Mainframe;
import noctua.logs.GerarLogs;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AnalisadorMetricas {

    public List<Alerta> analisarCapturas(
            List<Captura> capturas,
            List<Mainframe> mainframes,
            Empresa empresa,
            String chave) throws IOException {

        List<Alerta> alertas = new ArrayList<>();
        boolean registrosInvalidos = false;

        for (Captura captura : capturas) {

            if (mainframeAmbiguo(captura, mainframes, empresa)) {

                System.err.println("Mainframe ambíguo na empresa "
                        + empresa.getId() + ": "
                        + captura.getHostname());

                registrosInvalidos = true;
                continue;
            }

            List<Alerta> alertasCaptura = analisarCaptura(
                    captura,
                    mainframes,
                    empresa,
                    chave
            );

            alertas.addAll(alertasCaptura);
        }

        if (registrosInvalidos) {
            throw new IOException("CSV contém registros inválidos.");
        }

        return alertas;
    }

    private List<Alerta> analisarCaptura(
            Captura captura,
            List<Mainframe> mainframes,
            Empresa empresa,
            String chave) throws IOException {

        List<Alerta> alertas = new ArrayList<>();

        boolean encontrado = false;

        String statusCpu = "NORMAL";
        String statusRam = "NORMAL";
        String statusDisco = "NORMAL";

        System.out.println("\nHostname: " + captura.getHostname());
        System.out.println("CPU: " + captura.getCpu() + "%");
        System.out.println("RAM: " + captura.getRam() + "%");
        System.out.println("Disco: " + captura.getDisco() + "%");

        for (Mainframe mainframe : mainframes) {

            if (!corresponde(mainframe, empresa.getId(),
                    captura.getHostname())) {
                continue;
            }

            encontrado = true;

            System.out.println("Mainframe encontrado no banco: "
                    + mainframe.getIdMainframe());

            String tipo = mainframe.getTipo();

            Double valor = buscarValor(captura, tipo);

            if (valor == null) {
                System.out.println("Componente não reconhecido: " + tipo);
                continue;
            }

            double minimo = mainframe.getPicoMin();
            double maximo = mainframe.getPicoMax();

            System.out.println("Componente: " + tipo);
            System.out.println("Valor: " + valor + "%");
            System.out.println("Mínimo: " + minimo + "%");
            System.out.println("Máximo: " + maximo + "%");

            if (verificarLimite(valor, minimo, maximo)) {

                String prioridade = definirPrioridade(valor, minimo, maximo);

                Alerta alerta = gerarAlerta(
                        captura,
                        mainframe,
                        empresa,
                        valor,
                        chave,
                        prioridade
                );

                alertas.add(alerta);

                System.out.println("ALERTA: " + alerta.getMensagem());

                if ("CPU".equalsIgnoreCase(tipo)) {
                    statusCpu = "ALERTA";

                } else if ("RAM".equalsIgnoreCase(tipo)) {
                    statusRam = "ALERTA";

                } else if ("DISCO".equalsIgnoreCase(tipo)) {
                    statusDisco = "ALERTA";
                }

            } else {
                System.out.println("Dentro dos limites.");
            }
        }

        if (!encontrado) {
            System.out.println("Mainframe não cadastrado: "
                    + captura.getHostname());
        }

        registrarLog(captura, statusCpu, statusRam, statusDisco);

        return alertas;
    }

    private boolean corresponde(Mainframe mainframe,
                                int idEmpresa,
                                String hostname) {

        return mainframe.getIdEmpresa() == idEmpresa
                && mainframe.getHostname() != null
                && mainframe.getHostname().trim()
                .equalsIgnoreCase(hostname);
    }

    private Double buscarValor(Captura captura, String tipo) {

        if ("CPU".equalsIgnoreCase(tipo)) {
            return captura.getCpu();

        } else if ("RAM".equalsIgnoreCase(tipo)) {
            return captura.getRam();

        } else if ("DISCO".equalsIgnoreCase(tipo)) {
            return captura.getDisco();
        }

        return null;
    }

    private boolean verificarLimite(double valor,
                                    double minimo,
                                    double maximo) {

        return valor < minimo || valor > maximo;
    }

    private Alerta gerarAlerta(Captura captura,
                               Mainframe mainframe,
                               Empresa empresa,
                               double valor,
                               String chave,
                               String prioridade) throws IOException {

        return new Alerta(
                mainframe.getTipo(),
                obterDataHora(chave),
                empresa.getRazaoSocial(),
                captura.getHostname(),
                mainframe.getIdMainframe(),
                mainframe.getPicoMax(),
                mainframe.getPicoMin(),
                valor,
                prioridade,
                gerarIdAlerta(empresa, mainframe, chave, captura.getNumeroLinha())
        );
    }

    private String gerarIdAlerta(Empresa empresa, Mainframe mainframe, String chave, int numeroLinha) {
        return empresa.getId() + "/" + mainframe.getIdMainframe() + "/"
                + chave + "#" + mainframe.getIdComponente() + "-"
                + mainframe.getTipo().toUpperCase(Locale.ROOT) + "-" + numeroLinha;
    }

    private boolean mainframeAmbiguo(Captura captura,
                                     List<Mainframe> mainframes,
                                     Empresa empresa) {

        Integer idMainframe = null;

        for (Mainframe mainframe : mainframes) {

            if (corresponde(mainframe, empresa.getId(),
                    captura.getHostname())) {

                if (idMainframe != null
                        && !idMainframe.equals(mainframe.getIdMainframe())) {
                    return true;
                }

                idMainframe = mainframe.getIdMainframe();
            }
        }

        return false;
    }

    private String obterDataHora(String chave) throws IOException {

        int fimData = chave.length() - ".csv".length();

        String dataLote = chave.substring(fimData - 16, fimData);

        DateTimeFormatter formato =
                DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm")
                        .withResolverStyle(ResolverStyle.STRICT);

        try {
            LocalDateTime horario =
                    LocalDateTime.parse(dataLote, formato);

            return horario
                    .atZone(ZoneId.of("America/Sao_Paulo"))
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        } catch (DateTimeParseException e) {
            throw new IOException("Data inválida no nome do lote: "
                    + chave, e);
        }
    }

    private void registrarLog(Captura captura,
                              String statusCpu,
                              String statusRam,
                              String statusDisco) throws IOException {

        GerarLogs log = new GerarLogs();

        LocalDateTime agora = LocalDateTime.now();

        DateTimeFormatter formato =
                DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

        String horario = agora.format(formato);

        log.registrar(
                horario,
                captura.getHostname(),
                captura.getCpu(),
                statusCpu,
                captura.getRam(),
                statusRam,
                captura.getDisco(),
                statusDisco
        );

        System.out.println("Log registrado!");
    }

    private String definirPrioridade(double valor,
                                     double minimo,
                                     double maximo) {

        double diferenca;

        if (valor > maximo) {
            diferenca = valor - maximo;
        } else {
            diferenca = minimo - valor;
        }

        if (diferenca <= 5) {
            return "MODERADA";
        } else if (diferenca <= 15) {
            return "ALTA";
        } else {
            return "CRÍTICA";
        }
    }
}