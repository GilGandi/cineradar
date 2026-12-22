# CineRadar

App Android que mostra os **lançamentos de cada plataforma de streaming no Brasil** e busca qualquer filme ou série.

Versão atual: **1.2.0**

## O que faz

- **Lançamentos:** filmes, séries novas e temporadas novas que entraram em qualquer streaming no Brasil, ou para alugar ou comprar,
  (Netflix, Prime, Disney+, Max, Globoplay, Apple TV+, Paramount+…) nos últimos 30 dias.
  Só conta como lançamento o que estreou nos últimos 12 meses.
  Filtros locais por plataforma, tipo, gênero e "só dublados".
  "Chegou" é o dia em que o título entrou na **primeira** plataforma, contando aluguel e compra; entrar em outra
  depois não muda a data. O que só dá para alugar ou comprar aparece com "(aluguel)" ou "(compra)".
  Temporada que já estava no ar e ganhou episódio aparece como **Episódio novo**.
- **Notificação diária (por volta das 19h):** filmes com áudio em português, séries novas e temporadas novas das
  séries salvas. Dias sem novidade não geram notificação.
- **Buscar (avançada):** título em português ou no original, filme/série, vários gêneros (todos juntos ou qualquer um),
  ocultar infantis, só dublados, só legendados, ano de lançamento, ano em que chegou ao streaming no Brasil,
  número de temporadas e ordenação.
- **Detalhes (página própria):** trailer, sinopse, elenco, direção, notas IMDb/TMDB e, para cada plataforma,
  **áudio e legendas disponíveis**, com link direto.

## Fonte de dados

Uma só: a API GraphQL que o site [justwatch.com](https://www.justwatch.com/br) usa (`apis.justwatch.com/graphql`).
**Não é oficial**: pode mudar sem aviso. Se algum campo deixar de existir, o app tenta de novo com uma consulta mínima.
Não precisa de chave. Uso pessoal.

## Atualização dos lançamentos

O workflow `lancamentos.yml` roda quatro vezes por dia (por volta de 6h, 12h, 17h e 18h de Brasília) e salva no ramo `dados`:

- `lancamentos.json`: a lista dos últimos 30 dias, que o app lê;
- `chegadas.json`: a primeira data de chegada de cada título, guardada por 400 dias. Se o JustWatch mudar a data depois,
  vale a que já estava guardada.

Cada execução baixa só ontem e hoje; uma vez por semana os 30 dias são conferidos de novo.
O aparelho guarda uma cópia para abrir rápido e sem internet. Se o repositório não responder ou a lista estiver parada
há mais de um dia, o app baixa direto do JustWatch.

As regras ficam no módulo `core`, usado pelo app e pelo workflow. Para rodar à mão: `./gradlew :core:run --args="/caminho/da/pasta"`.

## Build e assinatura

O GitHub Actions compila a cada push em `main`. Quando o `versionName` muda, cria a release `vX.Y.Z` com o APK.
O APK é assinado com `app/cineradar.keystore` (fixo no repositório), para cada versão instalar por cima da anterior.

Localmente: `./gradlew assembleDebug` (precisa do Android SDK).
