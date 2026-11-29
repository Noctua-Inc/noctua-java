package noctua;

public class Empresa {
    private final int id;
    private final String pasta;
    private final String razaoSocial;
    private boolean pastaAmbigua;

    public Empresa(int id, String pasta, String razaoSocial) {
        this.id = id;
        this.pasta = pasta;
        this.razaoSocial = razaoSocial;
    }

    public int getId() {
        return id;
    }

    public String getPasta() {
        return pasta;
    }

    public boolean isPastaAmbigua() {
        return pastaAmbigua;
    }

    public void setPastaAmbigua(boolean pastaAmbigua) {
        this.pastaAmbigua = pastaAmbigua;
    }

    public String getRazaoSocial() {
        return razaoSocial;
    }
}
