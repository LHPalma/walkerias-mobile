# Walkerias (v1)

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

### Modos do mapa

- **Automático:** a camada de prédios 3D só aparece a partir do zoom escolhido (13 a 17).
  Abaixo dele, os prédios ficam planos.
- **Sempre 3D:** prédios 3D desde o zoom 13.
- **Só 2D:** sem extrusão e câmera sem inclinação.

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

## Créditos

- Mapa: © OpenStreetMap (colaboradores) · tiles do [OpenFreeMap](https://openfreemap.org) ·
  esquema OpenMapTiles. Renderização com MapLibre Native.
- Fontes: Silkscreen e IBM Plex Mono, ambas sob a SIL Open Font License (ver `licenses/`).
