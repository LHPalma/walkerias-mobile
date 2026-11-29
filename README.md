# Walkerias

App Android com widget que mostra no mapa a rota que você fez no dia. O mapa usa prédios
reais do OpenStreetMap levantados em 3D, em tons de cinza. A única cor é a posição atual.

## Como rodar

1. Abra a pasta no Android Studio (versão recente, com suporte ao AGP 9.5).
2. O Studio baixa o Gradle e as bibliotecas sozinho. Se pedir, instale a plataforma
   **Android 37.2** pelo SDK Manager (as bibliotecas do Compose de nov/2026 exigem).
3. Conecte o celular com a depuração USB ligada e clique em **Run**.

Pelo terminal:

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Depois de instalar, segure na tela inicial › Widgets › **Walkerias · rota de hoje**.

## Releases

Cada versão nova (o `versionName` em `app/build.gradle.kts`) vira um release no GitHub com o
APK, publicado pelo workflow `release.yml` a cada push na `main`. O APK é assinado com a chave
guardada no secret `WALKERIAS_KEYSTORE_B64` (o keystore em base64), a mesma dos APKs de teste,
então dá para instalar uma versão por cima da outra.

## O que tem na v1

| Parte | Onde está |
|---|---|
| Gravação em segundo plano (serviço com notificação fixa e botão Pausar) | `location/TrackingService.kt` |
| Banco local com os pontos (cada ponto guarda a origem: `app` ou, na v2, `google`) | `data/TrackDatabase.kt` |
| Ajustes (modo 3D/2D, zoom do automático, intervalo, só em movimento) | `data/SettingsRepository.kt` |
| Distância, tempo em movimento e paradas (+10 min num raio de 80 m) | `domain/DayStats.kt` |
| Estilo do mapa (cinza, prédios 3D pela altura real) | `map/MapStyle.kt` |
| Widget: retrato do mapa gerado a cada 15 min ou ao gravar | `widget/` |
| Telas: Hoje, Histórico, Ajustes e Ativar (permissões) | `ui/` |
| Simulação de caminhada (debug) | `location/DemoWalker.kt` |
| Importação do Google Maps | `data/GoogleTimelineImporter.kt` |
| Detecção do meio de transporte (a pé, bike, veículo, metrô) | `domain/ModeDetector.kt`, `data/ModeRepository.kt` |
| Sensores de movimento do Android (Activity Transition API) | `location/MotionHints.kt` |

### Modos do mapa

- **Automático:** a camada de prédios 3D só aparece a partir do zoom escolhido (13 a 17).
  Abaixo dele, os prédios ficam planos.
- **Sempre 3D:** prédios 3D desde o zoom 13.
- **Só 2D:** sem extrusão e câmera sem inclinação.

O nome das ruas (na Silkscreen da interface, em cinza, com glifos gerados por
`tools/glyphs` e guardados no APK; o processo está em `tools/glyphs/README.md`) aparece
por cima dos prédios: avenidas a partir do zoom 13, ruas menores a partir do 15. Dá para desligar
em Ajustes › Mapa. O widget fica sem nomes, porque no tamanho dele o texto não seria legível.

O widget segue o mesmo modo, a não ser que "Usar o mesmo modo no widget" esteja desligado
(aí ele fica sempre em 2D).

## Pontos de atenção

- **Bateria:** em Samsung, Xiaomi etc., libere o app da otimização de bateria (a tela Ativar
  tem o atalho), senão o sistema pode encerrar a gravação.
- **"Só em movimento"** usa o filtro de distância do próprio Android (um ponto a cada 20 m).
  Reconhecimento de atividade (andando/parado) fica para depois.
- **Play Store:** localização em segundo plano passa por uma revisão rígida do Google.
  Para uso pessoal, instalar o APK direto resolve.
- **Lugares** (dar nome às paradas) fica para depois.

## Importar do Google Maps

Em Ajustes › Importar, escolha o arquivo exportado da Linha do tempo
(no celular: Configurações › Localização › Serviços de localização › Linha do tempo ›
Exportar dados). O app lê trajetos, visitas e deslocamentos (e as posições brutas,
quando existem) e grava tudo com a origem `google`.

- Dias que o próprio app já gravou ficam com a gravação do app.
- Importar de novo substitui a importação anterior, sem duplicar.
- O Timeline guarda em média um ponto a cada 10 min, então as rotas importadas
  saem mais retas que as gravadas pelo app.

## Testes

```bash
./gradlew testDebugUnitTest
```

Tudo roda na JVM, sem emulador; o relatório fica em
`app/build/reports/tests/testDebugUnitTest/index.html`. O GitHub Actions roda os testes e
gera o APK de debug a cada push na `main` (`.github/workflows/ci.yml`).

| O que | Como | Onde |
|---|---|---|
| Distância, paradas, formatos | JUnit puro | `test/.../domain/StatsCalculatorTest.kt` |
| Resumo do ano, lugares, modos | JUnit puro | `test/.../domain/YearSummaryCalculatorTest.kt` |
| Meio de transporte | JUnit + trajetos sintéticos (`SyntheticDay`) | `test/.../domain/ModeDetectorTest.kt` |
| Importação do Google (Android, iPhone, Takeout) | Robolectric + Room em memória | `test/.../data/GoogleTimelineImporterTest.kt` |
| Consultas do banco, reprocessamento, migrações | Robolectric + `MigrationTestHelper` | `test/.../data/DatabaseTest.kt` |

- `testutil/Track.kt` monta trajetos em metros a partir do MASP, para os números esperados
  saírem de conta simples.
- Os arquivos em `test/resources/timeline/` são sintéticos, no formato de cada export.
  Nenhum dado real de localização vai para o repositório.
- Ao mudar uma entidade do Room, suba a versão do banco, adicione a migração e um caso em
  `MigrationTest`. Os esquemas exportados em `app/schemas` entram nos assets de debug só
  para esse teste.

## Meio de transporte

O app separa cada viagem do dia em trechos e dá um meio de transporte a cada um, só com
regras (a mesma linha do trackintel, Dawarich e GeoPulse):

1. Corta o dia nas paradas longas (10 min num raio de 80 m).
2. Rotula cada intervalo entre pontos como "a pé" ou "sobre rodas" pela velocidade
   suavizada (mediana em ±75 s, histerese entre 8,3 e 10 km/h).
3. Se os sensores de movimento estão liberados (Ajustes › Meio de transporte), as dicas
   do Android têm prioridade: um ônibus parado no trânsito continua veículo.
4. Limpa os ruídos: espirro de GPS vira a pé; semáforo ou ponto de até 3 min no meio de
   um trecho de veículo continua veículo. As bordas são ajustadas para o ônibus começar
   quando sai do ponto.
5. Classifica pelo percentil 95 da velocidade, mediana, tempo parado e buracos de sinal.
   Sinal que some por minutos numa velocidade de trilho vira **metrô**.

Ônibus × carro × trem fica como **VEÍCULO** por enquanto (próxima etapa: cruzar com
linhas de trilho, estações e pontos de ônibus do OpenStreetMap). Toque num trecho da
linha do tempo para corrigir; a correção não é sobrescrita quando o dia é reprocessado.

Para testar sem sair de casa: Ajustes › Debug › **Gerar ônibus + metrô de ontem**.

## Explorar

A aba EXPLORAR tem três mapas, que não se misturam: RUAS, REGIÕES e LINHAS.

**RUAS.** Cada rua de cada bairro onde você andou. A rua é **descoberta** quando você anda
90% dela (a até ~25 m do eixo, para valer pela calçada). As duas pistas de uma avenida contam
como uma rua só, e a rua que atravessa dois bairros conta uma vez em cada um. O placar é por
bairro (X / Y ruas) e da cidade (total de ruas descobertas, sem porcentagem). No mapa, o fundo
fica escurecido e sem nomes: rua a descobrir é um pontilhado apagado, rua andando fica amarela
(o trecho já andado mais grosso) e rua descoberta fica branca, com o nome. Toque numa rua para
ver quanto falta.

As ruas não vêm no APK: o app baixa do OpenStreetMap (Overpass) as ruas de cada bairro onde
você abriu névoa, até 6 bairros por vez, respeitando o "só no Wi-Fi", e já soma os dias
gravados antes. Entram as vias com nome por onde dá para andar (de residencial a avenida),
sem rodovia com `foot=no`, túnel ou via privada. Ficam em `files/streets/<bairro>.json`.

**LINHAS.** A coleção de linhas sobre trilhos de SP: Metrô (com monotrilho, ViaQuatro e
ViaMobilidade), CPTM e TIC: 15 linhas, 184 estações, embutidas no app a partir do
OpenStreetMap (`tools/rail/build.py`). Cada trecho de metrô/trem do dia vira uma viagem: a
estação mais perto de onde o trecho começa (até 350 m) é o embarque, a do fim é o desembarque,
e o caminho entre elas pelos trilhos (com baldeações) é deduzido, já que no túnel quase não há
GPS. Embarque, desembarque e baldeação deixam a estação **VISITADA**; as do meio ficam **DE
PASSAGEM**; os trechos entre estações percorridos ficam cheios no mapa. Placar: estações X / Y
por linha, trechos e linhas completas. Veículo sem modo definido só conta se o GPS estiver
colado no trilho (para não confundir uma avenida paralela com a linha de trem).

**REGIÕES**: a cidade começa coberta por uma névoa pixelada e vai abrindo onde você anda.

- A cidade é dividida em quadrados de ~40 m. Andar, correr ou pedalar abre uma faixa de
  ~30 m de cada lado do caminho; uma parada de 10+ min abre o lugar. Carro, ônibus e metrô
  só abrem se a chave Ajustes › Explorar › **Veículos contam na descoberta** estiver ligada.
- Dar a volta no quarteirão abre o miolo (até 14 quadrados fechados pelo caminho), para não
  sobrar névoa dentro de quadras onde não dá para entrar.
- Cada bairro tem um estado: **NÃO VISITADO** (◇ vazio), **DE PASSAGEM** (◇ meio cheio:
  só cruzou de veículo, ou ficou pouco) e **VISITADO** (parada de 10+ min ou 2% do bairro
  aberto a pé). O % liberado é quadrados abertos ÷ área do bairro, com os níveis
  RECONHECIDO (0–24), MAPEADO (25–49), INFILTRADO (50–74), DOMINADO (75–99) e LIBERADO (100).

**Bairros de qualquer cidade.** São Paulo (96 distritos) vem no app. Quando você anda
numa cidade que ainda não tem dados, o app baixa os bairros sozinho do OpenStreetMap
(Overpass API) e escolhe o nível que divide a cidade: `admin_level` 9 ou 10, o que tiver
mais divisões. Em SP são os distritos (9); em São Caetano do Sul, os bairros (10). Com
**Baixar bairros só no Wi-Fi** ligado (padrão), o download espera uma rede sem limite de
dados. Ajustes › Explorar › **Baixar bairros de onde estou** força o download. Cidade sem
bairros cadastrados no OSM abre a névoa normalmente, só sem a contagem por bairro.

Os arquivos ficam em `files/regions/<id-da-relação>.json`. O de SP foi gerado com o mesmo
formato a partir do Overpass (limites simplificados a 5 m).

**Hotspots.** No mapa de REGIÕES, os bairros visitados ou de passagem mostram placas ✓
amarelas: lugares para fazer check-in, como o City Hotspots do Watch Dogs. O check-in é com
toque: o app pega a posição na hora e vale a até 60 m do lugar (em parque ou estádio, em
qualquer parte da área), um por dia em cada lugar. Placa cheia = já fez check-in.

Por enquanto só São Paulo, num arquivo embutido (842 lugares) gerado do OpenStreetMap por
`tools/hotspots/build.py`: tudo com Wikidata (museus, igrejas, teatros, parques, estádios…)
mais os achados sem Wikidata (arte pública, monumentos, memoriais, mirantes). O código do
Wikidata e o link da Wikipedia já ficam guardados para o texto de cada lugar, que vem depois.
Outras cidades: issue #2.

**Efeitos.** Ajustes › Efeitos tem três modos: PERFORMANCE (sem animações), BELEZA (tudo
ligado, o padrão) e AVANÇADO, para ligar um por um: névoa animada, pontos na névoa, névoa
detalhada (desligada vira um cinza liso) e câmera animada (vale também para o mapa do HOJE).

## Créditos

- Mapa: © OpenStreetMap (colaboradores) · tiles do [OpenFreeMap](https://openfreemap.org) ·
  esquema OpenMapTiles. Renderização com MapLibre Native.
- Limites de bairros: © colaboradores do OpenStreetMap, sob a ODbL, via Overpass API.
- Fontes: Silkscreen e IBM Plex Mono, ambas sob a SIL Open Font License (ver `licenses/`).
