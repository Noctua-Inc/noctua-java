package noctua;

public class Alerta {
    private String idAlerta;
    private Integer id;
    private String hostname;
    private String componente;
    private Double valor;
    private Double limiteMin;
    private Double limiteMax;
    private String dataHora;
    private String empresa;
    private String prioridade;

    public Alerta(String componente, String dataHora, String empresa,
                  String hostname, Integer id, Double limiteMax, Double limiteMin, Double valor, String prioridade,
                  String idAlerta
    ) {
        this.idAlerta = idAlerta;
        this.componente = componente;
        this.dataHora = dataHora;
        this.empresa = empresa;
        this.hostname = hostname;
        this.id = id;
        this.limiteMax = limiteMax;
        this.limiteMin = limiteMin;
        this.valor = valor;
        this.prioridade = prioridade;
    }

    public String getIdAlerta() {
        return idAlerta;
    }

    public void setIdAlerta(String idAlerta) {
        this.idAlerta = idAlerta;
    }

    public String getMensagem() {

        if (valor < limiteMin) {

            return hostname + " - " + componente
                    + " abaixo do limite mínimo: "
                    + valor + "% (mínimo: "
                    + limiteMin + "%)";
        }

        return hostname + " - " + componente
                + " acima do limite máximo: "
                + valor + "% (máximo: "
                + limiteMax + "%)";
    }

    public String getPrioridade() {
        return prioridade;
    }

    public void setPrioridade(String prioridade) {
        this.prioridade = prioridade;
    }

    public String getComponente() {
        return componente;
    }

    public void setComponente(String componente) {
        this.componente = componente;
    }

    public String getDataHora() {
        return dataHora;
    }

    public void setDataHora(String dataHora) {
        this.dataHora = dataHora;
    }

    public String getEmpresa() {
        return empresa;
    }

    public void setEmpresa(String empresa) {
        this.empresa = empresa;
    }

    public String getHostname() {
        return hostname;
    }

    public void setHostname(String hostname) {
        this.hostname = hostname;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public Double getLimiteMax() {
        return limiteMax;
    }

    public void setLimiteMax(Double limiteMax) {
        this.limiteMax = limiteMax;
    }

    public Double getLimiteMin() {
        return limiteMin;
    }

    public void setLimiteMin(Double limiteMin) {
        this.limiteMin = limiteMin;
    }

    public Double getValor() {
        return valor;
    }

    public void setValor(Double valor) {
        this.valor = valor;
    }
}
