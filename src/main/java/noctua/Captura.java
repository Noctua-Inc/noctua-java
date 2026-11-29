package noctua;

public class Captura {
    private String hostname;
    private Double cpu;
    private Double ram;
    private Double disco;
    private final Integer numeroLinha;

    public Captura(String hostname, Double cpu,
                   Double ram, Double disco, Integer numeroLinha) {

        this.hostname = hostname;
        this.cpu = cpu;
        this.ram = ram;
        this.disco = disco;
        this.numeroLinha = numeroLinha;
    }



    public Integer getNumeroLinha() {
        return numeroLinha;
    }

    public Double getCpu() {
        return cpu;
    }

    public void setCpu(Double cpu) {
        this.cpu = cpu;
    }

    public Double getDisco() {
        return disco;
    }

    public void setDisco(Double disco) {
        this.disco = disco;
    }

    public String getHostname() {
        return hostname;
    }

    public void setHostname(String hostname) {
        this.hostname = hostname;
    }

    public Double getRam() {
        return ram;
    }

    public void setRam(Double ram) {
        this.ram = ram;
    }
}
