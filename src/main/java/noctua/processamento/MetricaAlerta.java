package noctua.processamento;

public enum MetricaAlerta {
    CPU("cpu", "uso", "Porcentagem_CPU"),
    RAM("ram", "uso", "Porcentagem_RAM"),
    DISCO("disco", "ocupacao", "Porcentagem_Disco"),
    SWAP("swap", "uso", "Swap");

    public final String componente;
    public final String campo;
    public final String colunaCsv;

    MetricaAlerta(String componente, String campo, String colunaCsv) {
        this.componente = componente;
        this.campo = campo;
        this.colunaCsv = colunaCsv;
    }

    public String identificar() {
        return componente + "." + campo;
    }
}
