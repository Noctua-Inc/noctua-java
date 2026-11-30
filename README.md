# Lambda de alertas do Noctua

A função `alertas-noctua` acompanha CPU, RAM, disco e swap. Ela recebe arquivos do S3, consulta os limites do mainframe no MySQL e abre um chamado no Jira quando identifica um novo desvio.

## Como funciona

1. O S3 aciona a Lambda quando um lote medido ou uma previsão é gravado.
2. A Lambda identifica a empresa e o hostname pela chave do objeto e busca os limites do equipamento no MySQL.
3. Na Silver, compara as medições do CSV com os limites. Na Gold, avalia os pontos de previsão para a próxima hora.
4. Quando detecta um novo desvio, reserva a abertura no S3 e registra a chave do chamado após a confirmação do Jira.

O controle fica em `<empresa>/04-controle/<hostname>/jira/`. O arquivo `medidos.json` guarda o estado dos alertas da Silver, e `preditivos.json` guarda o estado dos alertas da Gold. Enquanto o mesmo desvio estiver ativo, a Lambda atualiza a última evidência e usa o chamado existente. Uma medição dentro da faixa encerra o desvio medido no controle. Para encerrar um desvio preditivo, a previsão precisa cobrir a janela completa de uma hora com intervalos de até 10 minutos.

## Gatilhos no S3

Configure as notificações para eventos de criação de objetos e use o **prefixo exato da empresa já usado pela captura**. Como o filtro termina na camada, as regras atendem todos os mainframes da empresa.

| Entrada | Prefixo do filtro | Sufixo do filtro | Regras |
| --- | --- | --- | --- |
| Lotes medidos | `<empresa>/02-silver/` | Uma regra por final de `0.csv` a `9.csv` | 10 |
| Previsões | `<empresa>/03-gold/` | `/previsoes.json` | 1 |

As dez regras da Silver cobrem o último dígito do minuto no nome do lote. O filtro genérico `.csv` se sobreporia aos filtros `_historico.csv` e `_silver.csv` usados pela Silver2Gold.

Exemplo de chaves para o hostname `laptop-Itz_4thu`:

```text
<empresa>/02-silver/laptop-Itz_4thu/laptop-Itz_4thu_2026-11-30_19-33.csv
<empresa>/03-gold/laptop-Itz_4thu/previsoes.json
```

O CSV precisa conter `Timestamp`, `HostName` e as colunas das métricas avaliadas, como `Porcentagem_CPU`. O JSON precisa ter `gerado_em` e os pontos em `componentes.<componente>.<metrica>.graficos.previsao`, com `horario`, `valor` e unidade `%` na métrica.

## Compilação e configuração

Com Java 21, rode `mvn clean package` na raiz do projeto. Publique `target/noctua-java-1.0-SNAPSHOT-jar-with-dependencies.jar` com runtime Java 21 e handler `noctua.lambda.EntradaAlertas::handleRequest`.

| Configuração | Variáveis |
| --- | --- |
| MySQL | `DB_HOST`, `DB_USER`, `DB_PASSWORD`. `DB_PORT` e `DB_NAME` têm padrões `3306` e `noctua_bd` |
| Jira | `JIRA_BASE_URL`, `JIRA_EMAIL`, `JIRA_API_TOKEN`. `JIRA_PROJECT_KEY` e `JIRA_ISSUE_TYPE` têm padrões `SUP` e `Tarefa` |
| Fuso do CSV | `CSV_TIME_ZONE`, com padrão `America/Sao_Paulo` |

A implantação usa uma sub-rede privada para acessar o MySQL, um endpoint de VPC para o S3 e um NAT Gateway para alcançar o Jira por HTTPS. A role da Lambda precisa ler as entradas e o controle no S3, gravar o controle e publicar logs no CloudWatch. O bucket precisa de permissão para invocar a função.

## Como testar

Envie um arquivo de teste para a chave esperada e abra o grupo `/aws/lambda/alertas-noctua` no CloudWatch. A mensagem `Chamado confirmado:` indica que o Jira devolveu a chave de um novo chamado. Se já houver um alerta ativo para a mesma métrica e direção, confira a atualização da última evidência no JSON de controle. Se aparecer `Sem limites cadastrados`, confira a empresa, o hostname e os parâmetros do mainframe no MySQL.
