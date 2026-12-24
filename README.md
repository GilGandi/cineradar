# CineRadar

App Android que mostra os **lançamentos de cada plataforma de streaming no Brasil** e busca qualquer filme ou série.

Versão atual: **1.10.1**

## O que faz

- **Estreias:** filmes, séries novas e temporadas novas que chegaram a qualquer streaming no Brasil, ou para alugar ou
  comprar, hoje, nos últimos 7 dias ou nos últimos 30 dias (sempre contando hoje, não o mês do calendário). Só conta o que estreou nos últimos 12 meses.
  Filmes, Séries e Episódios novos ficam em seções próprias, com filtros por gênero e "Em português" (dublado ou nacional).
  A data é a da chegada à **primeira** plataforma, contando aluguel e compra; entrar em outra depois não a muda.
  Os filtros continuam na próxima vez que o app abrir.
- **Custo:** junto dos filtros, quanto custa ter tudo o que está na lista: a combinação mais barata de assinaturas por um
  mês, mais a compra do que só existe nas lojas. Também mostra o valor alugando e o de comprar tudo o que está à venda.
  Usa o plano mensal mais barato sem anúncios de cada plataforma; canal do Prime Video soma o Prime. O que não tem
  preço informado fica fora da soma e é avisado. "Atualizar preços agora" consulta sem esperar a consulta mensal.
- **Em breve:** estreias com dia marcado no streaming e nos cinemas, com lembrete. "Em português" (ligado de início) mostra só
  produções brasileiras, títulos que já têm áudio em português e temporadas novas de séries já dubladas. O JustWatch não informa
  a dublagem antes da estreia: o rótulo é "Deve ter dublagem", o resto fica de fora e o app diz quantos são.
- **Populares:** os 100 filmes ou séries mais populares no Brasil hoje, nos últimos 7 ou nos últimos 30 dias, pelo ranking do
  JustWatch, com quem subiu, caiu ou entrou. "Em português" esconde o resto sem mudar o lugar de cada um. O ranking mede o
  interesse de quem usa o JustWatch, não a audiência das plataformas.
- **Buscar:** pelo título ou explorando por tipo, gêneros (todos juntos ou qualquer um), áudio em português, ano de
  lançamento, número de temporadas, nota e ordenação. "Ocultar infantis" só vale ao explorar: quem digita um nome vê tudo.
- **Detalhes:** onde assistir com áudio, legendas, planos e preços; notas, sinopse, elenco, trailer, parecidos e compartilhar.
- **Salvos:** para ver e assistidos, acompanhamento de séries por episódio, sorteio "O que ver hoje?" e sugestões "Para você".
- **Backup:** salvos, assistidos, áudio descoberto, chave e ajustes entram no backup do Google do Android, se ele estiver ligado.
- **Notificação diária** (padrão: 19h): filmes e séries novos em português; e, para os salvos, chegada ao streaming, dublagem,
  temporada nova e preço menor. Cada tipo pode ser desligado em Configurações. Dias sem novidade não geram notificação.
- **Widget** com as estreias do último dia.

## Fonte de dados

Quase tudo vem da API GraphQL que o site [justwatch.com](https://www.justwatch.com/br) usa (`apis.justwatch.com/graphql`).
**Não é oficial**: pode mudar sem aviso. Se algum campo deixar de existir, o app tenta de novo com uma consulta mínima.
Os textos são pedidos em `pt-BR`; `pt` traz títulos e sinopses de Portugal, usados só quando falta a tradução brasileira.
As notas também vêm do JustWatch: título recém-lançado ou pouco conhecido fica sem nota até ele publicar uma.
Não precisa de chave. Uso pessoal.

### Áudio da Netflix

O JustWatch não informa o áudio da Netflix. Ele vem de três fontes:

**Página do título na Netflix**, aberta no aparelho, sem conta, num navegador invisível, na versão para computador (a de celular
desvia para o aplicativo dela). Por conta própria o app só lê os lançamentos do dia que a
wiki não confirma, uma página por vez, com pausa; título aberto e sem áudio também é lido. Se a Netflix recusar, o app para até o dia seguinte.
Os termos de uso e o `robots.txt` dela não permitem leitura automática: por isso o uso é mínimo, e pode deixar de funcionar.

**[Dublagem Wiki](https://dublagem.fandom.com)** (CC BY-SA), escrita por fãs. O coletor procura nela os lançamentos, as estreias futuras
e os populares da Netflix, uma vez por dia cada título, e publica `dublagens.json`. Só vale a página com dublagem brasileira em que o tipo,
o ano e o título original ou o país batem. Não achar não prova nada. Não precisa de chave.

**[Streaming Availability](https://www.movieofthenight.com/about/api)**, com a chave que a pessoa cola em Configurações (do site deles ou
da RapidAPI). Se ela souber o áudio, vale o dela.

- **A chave** fica nos dados do app, no aparelho: nunca vai para o repositório nem para o GitHub Actions, e as atualizações a preservam.
- **O uso** mostrado é o que o serviço manda nos cabeçalhos de cada resposta (`x-quota-*` no site deles, `x-ratelimit-*` na RapidAPI). O app não faz conta própria.
- **Para gastar pouco:** o que a wiki confirma não é consultado. Uma vez por dia o app lê a lista de novidades da Netflix, com 25 títulos
  por requisição, e guarda o áudio de todos. Só o que faltar é consultado um por um: série com mais de uma temporada (a lista não as
  separa), ranking, "Em breve" e títulos abertos.
- **Repetição:** ninguém é consultado duas vezes, com duas exceções. Lançamento sem dublagem é conferido a cada duas semanas (uma, se
  falta só a temporada) enquanto está na lista. Título aberto e sem resposta, depois de uma semana.
- **Quem acabou de chegar** espera até 2 dias pela lista de novidades antes de ser consultado sozinho, a não ser que a pessoa o abra.
- **Sem os idiomas no Brasil,** vale a dublagem brasileira que a Netflix tem em outro país. Todos os países custam uma requisição.
- **Sem o código do IMDb,** o app procura pelo nome e só aceita o que aponta para a mesma página da Netflix.
- **Reserva:** com 100 requisições ou menos, só os títulos abertos são consultados.

O JustWatch marca toda a Claro tv+ como assinatura, até o que é aluguel. Filme que outra loja aluga ou vende conta como aluguel
também na Claro. Ela só aparece no feed de novidades, então os detalhes a completam com o que está na lista.

## Atualização dos lançamentos

O workflow `lancamentos.yml` roda a cada 2 horas e salva no ramo `dados`:

- `lancamentos.json`: a lista dos últimos 30 dias, que o app lê;
- `avisos.json`: chegadas, temporadas, dublagens e quedas de preço dos últimos 14 dias, de títulos de qualquer ano. O app usa
  as que são de títulos salvos;
- `embreve.json`: estreias com dia marcado;
- `planos.json`: o plano mensal mais barato sem anúncios de cada plataforma, para o custo, consultado uma vez por mês;
- `dublagens.json`: títulos da Netflix que a Dublagem Wiki confirma como dublados;
- `chegadas.json`: a primeira data de chegada de cada título, guardada por 400 dias. Se o JustWatch mudar a data depois,
  vale a que já estava guardada.

Cada execução baixa só ontem e hoje; uma vez por dia confere notas, áudio e ofertas da lista, e uma vez por semana os 30 dias.
O JustWatch recusa quem faz pedidos demais (HTTP 429): o coletor espera e insiste por até 2 minutos, publica o que veio e pede só os dias que faltaram na execução seguinte.

### Preços das assinaturas

O JustWatch demora meses para atualizar os preços das grandes plataformas e não diz quais planos têm anúncios. Por isso:

- as principais são lidas uma vez por mês, ou pelo botão do app: Disney+, HBO Max, Paramount+ e Crunchyroll na App Store do Brasil,
  Apple TV no site da Apple, Netflix e Globoplay no Assista Tudo, Prime Video no Canaltech. Os endereços ficam em `PlanPrices.kt`;
- Assista Tudo e Canaltech podem atrasar, então só corrigem o preço para cima. Se uma página não responder, vale o último preço
  conhecido, e a tela avisa;
- `core/src/main/resources/precos.json` é o ponto de partida. Para corrigir um preço à mão, mude também `checkedAt`;
- o resto vem do JustWatch, e aparece com * na tela.

**O app só lê esses arquivos**: nunca monta a lista direto do JustWatch. Guarda uma cópia para abrir rápido e sem internet.
Se o GitHub atrasar, a lista fica como estava e o app avisa depois de 12 horas. Populares, busca, detalhes e sugestões consultam o JustWatch
na hora, porque dependem do que a pessoa pediu.

As regras ficam no módulo `core`, usado pelo app e pelo workflow. Para rodar à mão: `./gradlew :core:run --args="/caminho/da/pasta"`.

## Build e assinatura

O GitHub Actions compila a cada push em `main`. Quando o `versionName` muda, cria a release `vX.Y.Z` com o APK.
O APK é assinado com `app/cineradar.keystore` (fixo no repositório), para cada versão instalar por cima da anterior.

Localmente: `./gradlew assembleDebug` (precisa do Android SDK).
