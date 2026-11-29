
package noctua.bd;

public class Mainframe {

    private Integer idMainframe;
    private Integer idEmpresa;
    private String hostname;
    private Integer idComponente;
    private String tipo;
    private Double picoMin;
    private Double picoMax;

    public Mainframe(Integer idMainframe, Integer idEmpresa, String hostname,
                     Integer idComponente, String tipo, Double picoMin, Double picoMax) {
        this.idMainframe = idMainframe;
        this.idEmpresa = idEmpresa;
        this.hostname = hostname;
        this.idComponente = idComponente;
        this.tipo = tipo;
        this.picoMin = picoMin;
        this.picoMax = picoMax;
    }

    public int getIdMainframe() {
        return idMainframe;
    }

    public int getIdEmpresa() {
        return idEmpresa;
    }

    public String getHostname() {
        return hostname;
    }

    public int getIdComponente() {
        return idComponente;
    }

    public String getTipo() {
        return tipo;
    }

    public Double getPicoMin() {
        return picoMin;
    }

    public Double getPicoMax() {
        return picoMax;
    }
}
