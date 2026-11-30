package noctua.bd;

import noctua.processamento.MetricaAlerta;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ConsultaLimitesAlertas {
    private final JdbcTemplate jdbc;

    public ConsultaLimitesAlertas(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static ConsultaLimitesAlertas conectar(String host, String porta, String banco, String usuario, String senha) {
        var fonte = new DriverManagerDataSource("jdbc:mysql://" + host + ":" + porta + "/" + banco
                + "?connectTimeout=10000&socketTimeout=15000", usuario, senha);
        fonte.setDriverClassName("com.mysql.cj.jdbc.Driver");
        return new ConsultaLimitesAlertas(new JdbcTemplate(fonte));
    }

    public List<Mainframe> buscar(String empresa, String hostname) {
        var limites = new ArrayList<Mainframe>();
        jdbc.query("""
                SELECT m.id_mainframe, m.fk_empresa, m.hostname, c.id_componente, c.tipo,
                       CASE c.tipo WHEN 'CPU' THEN p.cpu_pct_min WHEN 'RAM' THEN p.ram_pct_min
                                   WHEN 'DISCO' THEN p.disco_pct_min WHEN 'SWAP' THEN p.swap_pct_min END AS minimo,
                       CASE c.tipo WHEN 'CPU' THEN p.cpu_pct_max WHEN 'RAM' THEN p.ram_pct_max
                                   WHEN 'DISCO' THEN p.disco_pct_max WHEN 'SWAP' THEN p.swap_pct_max END AS maximo
                FROM mainframe m
                JOIN empresa e ON e.id_empresa = m.fk_empresa
                JOIN parametro p ON p.id_mainframe = m.id_mainframe
                JOIN componente c ON c.id_componente = p.id_componente
                WHERE REPLACE(LOWER(e.razao_social), ' ', '_') = ? AND m.hostname = ?
                  AND c.tipo IN ('CPU', 'RAM', 'DISCO', 'SWAP')
                """, linha -> {
            var metrica = MetricaAlerta.valueOf(linha.getString("tipo"));
            var mainframe = new Mainframe(linha.getInt("id_mainframe"), linha.getInt("fk_empresa"),
                    linha.getString("hostname"), linha.getInt("id_componente"), linha.getString("tipo"),
                    linha.getObject("minimo", Double.class), linha.getObject("maximo", Double.class));
            for (Mainframe limite : limites) {
                if (limite.getTipo().equals(mainframe.getTipo())) {
                    throw new IllegalStateException("Limites duplicados para " + metrica.identificar());
                }
            }
            limites.add(mainframe);
        }, empresa, hostname);
        limites.sort(Comparator.comparing(limite -> MetricaAlerta.valueOf(limite.getTipo())));
        return limites;
    }
}
