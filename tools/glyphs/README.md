# Glifos do mapa

Os nomes das ruas no mapa usam a mesma Silkscreen da interface. Este documento explica
por que isso exige um passo extra, como os glifos são gerados e como o "I" ganhou serifas
sem mexer no arquivo da fonte.

## Por que o mapa não usa o .ttf direto

O MapLibre não lê arquivos de fonte. Ele desenha texto a partir de **glifos SDF** (*signed
distance field*): cada letra vira uma pequena imagem em tons de cinza em que cada pixel guarda
a distância até a borda da letra, não a cor. Na hora de desenhar, a GPU amplia essa imagem e
corta num valor fixo; como a distância varia suavemente, a borda sai nítida em qualquer tamanho,
rotação e inclinação do mapa.

Esses glifos ficam em arquivos `.pbf` (Protocol Buffers), um por faixa de 256 caracteres
(`0-255.pbf`, `256-511.pbf`…). O estilo do mapa diz onde buscá-los:

```json
"glyphs": "asset://glyphs/{fontstack}/{range}.pbf"
```

e cada camada de texto escolhe a fonte pelo nome (`"text-font": ["Silkscreen"]`). Para cada
caractere de um nome de rua, o MapLibre pede o arquivo da faixa correspondente; por isso todas
as 256 faixas existem, mesmo as vazias (~30 bytes cada).

Os arquivos ficam em `app/src/main/assets/glyphs/Silkscreen/` (~90 KB no total, quase tudo
na faixa latina). O texto do mapa funciona sem internet.

## O formato de um glifo

O formato segue `glyphs.proto` do Mapbox/MapLibre; `pbf.py` lê e escreve sem depender da
biblioteca protobuf.

| Campo | O que é |
|---|---|
| `id` | código Unicode |
| `bitmap` | `(width + 6) × (height + 6)` bytes: o SDF com 3 px de borda em volta |
| `width`, `height` | tamanho da letra em px, desenhada a 24 px |
| `left` | distância da origem até a borda esquerda |
| `top` | borda de cima **menos o ascender da fonte**: negativo e crescendo para baixo |
| `advance` | quanto o cursor anda até a próxima letra |

Convenções do node-fontnik (a ferramenta oficial), que o MapLibre espera:

- letra desenhada a **24 px**, **3 px** de borda, **raio 8**, **corte 0,25**;
- valor do pixel = `255 − 255 × (distância / 8 + 0,25)`, com distância positiva fora da
  letra e negativa dentro. Na borda o valor é **191**; dentro, sobe até 255;
- caixa (`left`, `top`, `width`, `height`) = contorno da letra a 24 px sem *hinting*, com
  cada lado arredondado; `advance` truncado.

> Pegadinha: `top` é negativo para cima. A borda de cima da letra fica em `y = −top`. Um
> preview que use `+top` mostra acentos caindo para baixo da letra e o ponto final lá no alto.

## Como `gen.py` gera os glifos

Para cada caractere que a fonte tem:

1. **Medidas a 24 px.** A FreeType (a mesma biblioteca que o Android usa para texto) carrega
   a letra a 24 px sem *hinting*; a caixa do contorno e o avanço viram `left`, `top`, `width`,
   `height` e `advance`.
2. **Desenho grande.** A mesma letra é desenhada 8× maior (192 px) e vira uma matriz de pixels
   ligados e desligados, encaixada na caixa de 24 px (mais a borda de 3 px), também em 8×.
3. **Distância.** `scipy.ndimage.distance_transform_edt` calcula, para cada pixel, a distância
   até o pixel de tinta mais próximo (fora da letra) e até o fundo mais próximo (dentro). A
   diferença dividida por 8 é a distância com sinal em px de 24.
4. **Redução.** Uma amostra no centro de cada bloco 8×8 dá o pixel do glifo final, convertido
   para 0–255 pela fórmula acima.
5. **Empacotar.** Os glifos de cada faixa vão para um `.pbf` com o nome da fonte.

Desenhar grande e reduzir dá a distância com precisão de 1/8 de pixel. Em fonte pixelada,
os cantos ficam retos.

### Conferido contra o oficial

O mesmo script foi rodado no Noto Sans Bold e comparado com os `.pbf` que o OpenFreeMap serve
(gerados pelo fontnik): 171 de 223 glifos com caixa idêntica (o resto difere em 1 px, por
versões diferentes da fonte) e diferença média de ~3/255 no desenho.

## O "I" com serifas (`--serif-i`)

Na Silkscreen o "I" é um traço de 1 pixel de largura. No mapa, em tamanho pequeno, ele parecia
uma barra solta. O arquivo `.ttf` **não foi alterado** (a interface do app continua com o "I"
original). A mudança acontece no passo 2, na matriz desenhada em 8×:

1. **Tamanho do pixel de desenho.** Numa fonte pixelada tudo segue uma grade. A largura do
   traço do "I" é exatamente 1 pixel de desenho (24 px reais a 192 px).
2. **Haste.** A haste é a coluna com tinta nas 5 linhas de baixo (altura das maiúsculas da
   Silkscreen).
3. **Serifas.** Uma barra de 3 pixels de desenho na linha de cima da haste e outra na de baixo.
4. **Espaço.** A letra anda 1 pixel de desenho para a direita e o `advance` ganha 2, para
   não encostar nas vizinhas.

Em Í, Ì, Î, Ï (e outros I acentuados) o acento acompanha o deslocamento. A partir daí, segue
o caminho normal (distância, redução, empacotar).

```
antes      depois
  #         ###
  #          #
  #          #
  #          #
  #         ###
```

Funciona porque a fonte é pixelada: a letra é só um conjunto de quadradinhos, então acrescentar
serifa é pintar mais quadradinhos antes de calcular a distância. Para mudar a interface também,
daria para editar o próprio `.ttf` com a biblioteca fontTools: na Silkscreen, cada pixel é um
quadrado no contorno.

## Gerar de novo ou trocar a fonte

```bash
pip install freetype-py numpy scipy pillow

# glifos
python3 -I tools/glyphs/gen.py --serif-i app/src/main/assets/glyphs/Silkscreen Silkscreen \
  app/src/main/res/font/silkscreen_regular.ttf

# conferir sem abrir o app
python3 -I tools/glyphs/preview.py app/src/main/assets/glyphs/Silkscreen /tmp/ruas.png \
  "AVENIDA PAULISTA" "RUA DA CONSOLAÇÃO" "AV. BRIGADEIRO LUÍS ANTÔNIO"
```

Para usar outra fonte:

1. Gere numa pasta com o nome da fonte, **sem espaços** (o nome vira caminho de arquivo):
   `assets/glyphs/<Nome>/`. Vários arquivos podem ser passados (por exemplo latin e
   latin-ext); cada caractere vem do primeiro que o tiver.
2. Troque `MapStyle.STREET_FONT` para o mesmo nome.
3. Rode os testes: `MapStyleTest.fonteDasRuasEstaNosAssets` confere se todas as faixas
   existem e se o nome bate.
4. Não use `--serif-i` em fontes que não sejam pixeladas.

Tamanho no mapa: fonte pixelada fica mais nítida em poucos tamanhos fixos (`"text-size":
["step", ["zoom"], 12, 17, 16]`) do que interpolando entre zooms.
