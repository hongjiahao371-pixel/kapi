#!/usr/bin/env python3
"""Original 24-unit monochrome category symbols, tinted at the Compose call site."""
from pathlib import Path
import argparse

DEFAULT = Path(__file__).resolve().parents[1] / 'kapi-android/app/src/main/res/drawable'
SYMBOLS = {}


def ring(x, y, r):
    return f'M{x-r:g},{y:g}a{r},{r} 0 1,0 {2*r:g},0a{r},{r} 0 1,0 {-2*r:g},0Z'


def box(x, y, w, h, r):
    return (f'M{x+r},{y}h{w-2*r}q{r},0 {r},{r}v{h-2*r}q0,{r} {-r},{r}'
            f'h{-w+2*r}q{-r},0 {-r},{-r}v{-h+2*r}q0,{-r} {r},{-r}Z')


def symbol(name, lines='', solid='', weight=1.85):
    if name in SYMBOLS or not (lines or solid):
        raise ValueError(name)
    SYMBOLS[name] = (lines, solid, weight)


# Each closed contour inside another is a transparent cutout (evenOdd).
# Keep fine open shapes separate so their strokes can overlap the silhouette.
def glyph(name, shape, detail='', weight=1.8):
    symbol(name, detail, shape, weight)


# Dining
glyph('bowl','M2.45,3.15Q2.5,2.2 3.32,2.2Q4.12,2.2 4.16,3.15L4.37,8.2A.65,.65 0 0,0 5.67,8.2L5.86,2.9Q5.9,2 6.7,2Q7.5,2 7.54,2.9L7.73,8.2A.65,.65 0 0,0 9.03,8.2L9.24,3.15Q9.28,2.2 10.08,2.2Q10.9,2.2 10.95,3.15L11.28,8.5C11.46,12 8.35,11.8 8.45,13.65L8.65,20.1A1.95,1.95 0 0,1 4.75,20.1L4.95,13.65C5.05,11.8 1.94,12 2.12,8.5ZM15.7,14.2Q13.6,14.2 13.85,12C14.35,6.1 17.8,2 19.9,2Q21.05,2 21.05,3.26V20.05A1.95,1.95 0 0,1 17.15,20.05L17.5,14.2Z')
glyph('lunch','M3,15A9,9 0 0,1 21,15Z'+box(1,16.5,22,2.4,1.2)+ring(12,5,1.65))
glyph('breakfast','M4,11C0,10 1,4 6,4H18C23,4 24,10 20,11V18Q20,21 17,21H7Q4,21 4,18Z'+ring(12,12.3,4)+ring(12,12.3,2.2))
glyph('hotpot','M3,10H21V14Q21,21 15,21H9Q3,21 3,14Z','M1.7,12H22.3M7,7C4,5 8,4 6,2M12.5,7C9.5,5 13.5,4 11.5,2M18,7C15,5 19,4 17,2')
glyph('bread','M2,13Q1,11 3.5,9L7,13Q8.8,13 8.4,11.5L5,7.7L8.7,5.5L12,9.4Q14,9.8 13.5,8L10.6,4.7C23,0 25,12 18,16L10,20C6,22 2,19 2,13Z')
glyph('dumpling','M1,14Q2,10 5,8L7,11Q9,12 8.6,10L6.8,6.8Q9,5.5 11,5.5V9Q12,10.6 13,9V5.5Q15,5.5 17.2,6.8L15.4,10Q15,12 17,11L19,8Q22,10 23,14C19,21 5,21 1,14Z')
glyph('cookie','M21.7,12A9.6,9.6 0 1,1 12,2.4Q12,7 16,7.5Q16,11.5 21.7,12Z'+ring(7.3,10.7,1.5)+ring(11,16,1.45)+ring(16.3,14,1.15), 'M17,3H17.2M21,7H21.2',2.1)
glyph('tea','M4.8,8.5H19.2L17.5,20Q17.2,22 15.3,22H8.7Q6.8,22 6.5,20Z'+ring(10,17.5,1.3)+ring(14.5,14.5,1.3)+box(3.5,5,17,2.2,1), 'M12,6L15,1.9H18')
glyph('coffee','M2,7H18V8H19C25,8 24,16 17,16Q15.5,18 13,18H8Q2,18 2,12ZM18,10V14Q21,14 21,11.7Q21,10 18,10Z'+box(2,19.5,17,2,1),'M8,4V2M12,4V2')
glyph('beer',box(3,8,13,14,2)+box(6.5,11,1.65,8,.8)+box(10.9,11,1.65,8,.8)+'M3,6.5Q2,3 6,3Q10,0 12,3Q17,2 16,6.5Z','M16,10H19Q21,10 21,12V15Q21,18 16,18',2.1)
glyph('scooter',ring(5.2,17.8,3.2)+ring(5.2,17.8,1.2)+ring(18.7,17.8,3.2)+ring(18.7,17.8,1.2)+box(2.8,6,8.6,6,1.5),'M3,13H11M8,17H12L16.8,10M14,4.5H17L19,15',2)
glyph('fruit','M12,8C5,3 0,9 3.7,16.6C7,24 9,20.7 12,20.7C15,20.7 17,24 20.3,16.6C24,9 19,3 12,8ZM12,5.6Q12,1 18,1.3Q17.7,5.9 12,5.6Z','M12,9L9.8,4')
glyph('cake','M2,13L16,7.6L22,13ZM2,14.4H22V17H2ZM2,18.4H22V21H2Z'+ring(13,5.2,2.2),'M14,5L16,2')
glyph('leaf','M5,18C0,6 13,5 20,2Q24,20 9,20L16,10Q16,9 15,9Z','M3,22L12,12')
glyph('basket','M3,11H21L19.5,19Q19.1,21 17,21H7Q4.9,21 4.5,19Z'+''.join(box(k,13,1.8,5.5,.9) for k in [7,11.1,15.2])+box(1,8,22,2,1),'M6,9L10,3M18,9L14,3',2.3)

# Transport
glyph('car','M2,10Q.2,8 2.7,8H4L5.1,5Q5.8,3 9,3H15Q18.2,3 18.9,5L20,8H21.3Q23.8,8 22,10L21,10.7Q22,11.6 22,14V18Q22,19 21,19V20Q21,21.4 19,21.4Q17,21.4 17,20V19H7V20Q7,21.4 5,21.4Q3,21.4 3,20V19Q2,19 2,18V14Q2,11.6 3,10.7ZM6,9H18L17,6Q16.7,5 15,5H9Q7.3,5 7,6Z'+box(4.4,12.6,4.1,2.5,1.2)+box(15.5,12.6,4.1,2.5,1.2))
glyph('taxi','M1,13Q1,11 4,11L6,7Q7,5 9,5H15Q17,5 18,7L20,11Q23,11 23,14V17H1ZM6,11H11V7H9Q8,7 6,11ZM13,7V11H18Q16,7 15,7Z'+box(9,2,6,1.8,.8),'M6,17V18M18,17V18',4.5)
glyph('bus',box(4,2,16,18,4)+box(6,7,12,6,1.5)+box(9,4,6,1.5,.7)+ring(8,16.4,1.3)+ring(16,16.4,1.3),'M6.5,19V21M17.5,19V21',2.8)
glyph('train',box(4,1.7,16,17,4)+box(6,5,5,7,1)+box(13,5,5,7,1)+ring(8,15.3,1.25)+ring(16,15.3,1.25),'M9,18L6,22M15,18L18,22',2.1)
symbol('bike',ring(5.3,16.8,3.5)+ring(18.7,16.8,3.5)+'M5.3,16.8L9,9L12,16.8H5.3M9,9H16L12,16.8M18.7,16.8L15,5H18M6,6H10',weight=1.95)
glyph('plane','M9.7,8.6L10,4Q10.2,1 12,1Q13.8,1 14,4L14.3,8.6L22,14V16.5L14,14V18.5L17,21V22.5L12,21.4L7,22.5V21L10,18.5V14L2,16.5V14Z')
glyph('fuel',box(3,2,12,19,2)+box(5,4.5,8,6,1.2),'M2,21H16M14,12H16Q17,12 17,14V17C17,20 21,20 21,17V9L18,5M18,6V9H21',2)
glyph('parking',box(3,3,18,18,4.5)+'M8,18V6H13C19,6 19,14 13,14H10.5V18ZM10.5,8V12H12.5C15.6,12 15.6,8 12.5,8Z')
glyph('wrench','M16,2A6,6 0 0,0 9,10L2.6,16.5C-.2,19.5 4.5,24.2 7.5,21.4L14,15A6,6 0 0,0 22,8L18,11L13,6Z'+ring(5.3,18.7,1.2))
glyph('road','M3,20L7,4Q7.2,3 8,3H16Q16.8,3 17,4L21,20Q21,21 20,21H4Q3,21 3,20Z'+box(11.25,4.5,1.5,3,.75)+box(11,9.5,2,3.5,1)+box(10.75,15,2.5,4,1.2))
glyph('suitcase',box(3,6,18,14,3)+box(7.6,9,1.7,8,.85)+box(14.7,9,1.7,8,.85),'M9,6V3H15V6M7,19V21M17,19V21',2.1)
glyph('beach','M2,11Q4,1 15,4Q23,6 22,16L16.5,14.6Q17,10 15,6L14.5,14L9,12.7L12,5.6Q8,8 7.2,12.3Z','M12,13L10,21M3,21H20',2)
glyph('hotel',box(2,13,20,5,1)+box(4,8,5,4,1.7)+'M10,12V8H19Q22,8 22,12Z','M2,6V20M22,16V20',2)
glyph('ticket','M2,7.5Q2,5.5 4,5.5H20Q22,5.5 22,7.5V9.7A2.3,2.3 0 0,0 22,14.3V16.5Q22,18.5 20,18.5H4Q2,18.5 2,16.5V14.3A2.3,2.3 0 0,0 2,9.7Z'+''.join(box(14,y,1.9,2.5,.9) for y in [6.75,10.75,14.75]))

# Shopping and home
glyph('bag','M4.9,9Q5,7.8 6.25,7.8H17.75Q19,7.8 19.1,9L20.4,18.4Q20.8,21.5 17.6,21.5H6.4Q3.2,21.5 3.6,18.4Z'+ring(8.6,11,1.15)+ring(15.4,11,1.15),'M8.6,8V6A3.4,3.4 0 0,1 15.4,6V8',2.15)
glyph('monitor',box(1,3,22,15,2.7)+box(3,5,18,9.5,1),'M12,17V21M8,21H16',2.2)
glyph('shirt','M8,3Q12,9 16,3L22,6Q23,6.6 22.6,8L21,12L18,11V19Q18,21 16,21H8Q6,21 6,19V11L3,12L1.4,8Q1,6.6 2,6Z')
glyph('plug','M5,8H19V12A7,7 0 0,1 5,12Z','M9,9V3M15,9V3M12,18V22',2.4)
glyph('lipstick',box(6.5,13,11,9,1.5)+'M8,11.5V6L16,2V11.5Z')
glyph('bottle',box(6,8,12,14,3)+box(12,12,4,1.6,.8)+box(12,16,4,1.6,.8)+'M7,6.6Q7,5 10,4Q10,1 12,1Q14,1 14,4Q17,5 17,6.6Z')
glyph('book','M10.8,6.4Q7,3.6 2.5,4.5V18.5Q7,17.6 10.8,20.4ZM13.2,6.4Q17,3.6 21.5,4.5V18.5Q17,17.6 13.2,20.4Z')
glyph('sofa','M2,14A2,2 0 0,1 6,14V15H18V14A2,2 0 0,1 22,14V19H2ZM4,10V8Q4,5 7,5H17Q20,5 20,8V10Q17,10 16.5,13.4H7.5Q7,10 4,10Z','M5,18V20M19,18V20',2)
glyph('cigarette',box(1,11.75,16,5.75,1)+'M19,11.75H22V17.5H19Z','M20,9C20,6 16,7 16,4')
symbol('recycle','M4,11A8,8 0 0,1 18.5,7.5M19,3V8H14M20,13A8,8 0 0,1 5.5,16.5M5,21V16H10',weight=2.6)
glyph('house','M4,11L12,4L20,11V19Q20,21 18,21H14V15Q14,14 13,14H11Q10,14 10,15V21H6Q4,21 4,19Z','M2,11L11,3.4Q12,2.6 13,3.4L22,11M18.6,7.9V4.5',2.3)
glyph('bulb','M9,17Q9,15 7.6,14A7,7 0 1,1 16.4,14Q15,15 15,17Z'+box(9,18.6,6,3,1.5))
glyph('key',ring(15.5,8.5,6.6)+ring(17,7,1.9),'M12,12L3,21M6,18L8.4,20.4',3.2)
glyph('building',box(4,2,16,20,2)+box(10,17,4,5,1)+''.join(box(i,j,2.8,2.8,.65) for i in (8,13.2) for j in (5,9,13)))
symbol('globe',ring(12,12,9)+'M3,12H21M12,3C6,8 6,16 12,21C18,16 18,8 12,3Z',weight=2)
glyph('water','M12,1.2C9,6 4.5,10 4.5,14A7.5,7.5 0 0,0 19.5,14C19.5,10 15,6 12,1.2ZM7,14Q8,13 9,14Q9,17 12,17Q13,18 12,19Q7,19 7,14Z')
glyph('gas','M10,1C12,7 4,9 4,14A8,8 0 0,0 20,14Q20,10 17,7L16,10Q15,4 10,1ZM12,12C8,16 8,20 12,20C16,20 16,16 12,12Z')
glyph('lotion',box(5,8,14,14,4)+box(8,13,8,3,1.5),'M9,8V6H15V8M12,6V3H18L20,4.5M7,3H12',2.1)
glyph('cart','M5,6H22L20,14Q19.7,15 18,15H7Z'+ring(9,20,1.8)+ring(17,20,1.8),'M2,3H4.5L7.2,16.2Q7.5,17 9,17H18',1.9)
glyph('store','M3,4H21L23,10Q22,14 17.5,11Q15,14 12,11Q9,14 6.5,11Q2,14 1,10ZM4,14H20V21H14V16H10V21H4Z')
glyph('soap',box(2,12,20,9,4.5)+ring(8,7,2.6)+ring(16.5,5,3.3)+ring(16.5,5,1.4))
symbol('scissors',ring(6,17.5,3.3)+ring(18,17.5,3.3)+'M8,15L18,3M16,15L6,3',weight=2.35)
glyph('broom','M3,17L10,8L19,15L15,22L11,21L13,17L9,20Z','M14,11L21,3',2.6)
glyph('tissue',box(2,11,20,10,2)+box(7,14,10,2,1)+'M8,9L6,3Q11,6 18,2L16,9Z')

# Entertainment and personal care
glyph('controller','M8,5H16C20,5 22,9 23,16Q23,21 19,19L15,16H9L5,19Q1,21 1,16C2,9 4,5 8,5ZM6.5,8V10H4.5V12H6.5V14H8.5V12H10.5V10H8.5V8Z'+ring(15,12,1.3)+ring(18,9.5,1.3))
glyph('movie',box(2,9,20,11,2)+'M10,11L16,14.5L10,18Z'+''.join('M%d,4h5l1.5,3.5h-5Z'%i for i in (2,9,16)))
glyph('mic',box(8.5,1.5,7,13.5,3.5),'M5,11A7,7 0 0,0 19,11M12,18V22M9,22H15',2.4)
glyph('tv',box(2.75,6.25,18.5,14,3)+'M9.6,9L17,13.25L9.6,17.5Z','M8,2L12,6L16,2',2)
symbol('dumbbell','M8,12H16M7,6V18M3,9V15M17,6V18M21,9V15',weight=3.1)
glyph('dice',box(3.5,3.5,17,17,4)+''.join(ring(x,y,1.55) for x,y in [(8,8),(16,8),(12,12),(8,16),(16,16)]))
glyph('tent','M12,5L23,20H15L12,14L9,20H1Z','M9.5,3L14,9M14.5,3L10,9',2)
glyph('vase','M7,3H17L15,9C20,13 19,18 16,21H8C5,18 4,13 9,9Z'+box(8,14,8,2,1))
glyph('hospital','M8.5,4Q8.5,2 10.5,2H13.5Q15.5,2 15.5,4V8.5H20Q22,8.5 22,10.5V13.5Q22,15.5 20,15.5H15.5V20Q15.5,22 13.5,22H10.5Q8.5,22 8.5,20V15.5H4Q2,15.5 2,13.5V10.5Q2,8.5 4,8.5H8.5Z')
glyph('pill','M4,12L12,4A5.66,5.66 0 0,1 20,12L12,20A5.66,5.66 0 0,1 4,12ZM6,13L9,10L14,15L11,18A3.54,3.54 0 0,1 6,13Z')
glyph('tooth','M12,4C3,0 1,7 5.5,18Q8.5,25 10,17Q12,10 14,17Q15.5,25 18.5,18C23,7 21,0 12,4Z')
glyph('shield','M12,1.7L21,5V11Q21,18 12,22Q3,18 3,11V5ZM6.7,11.5L10.6,15.6L17.6,8.6L16,7L10.6,12.4L8.3,10Z')
glyph('health','M12,21C10,19 0,13 2,7Q5,0 12,6Q19,0 22,7C24,13 14,19 12,21Z')
glyph('cap','M.6,8.7L12,3L23.4,8.7L12,14.4ZM5,13L12,16.5L19,13V17Q12,22 5,17Z','M22,9V16',2.1)
glyph('school','M1,9L12,2L23,9Z'+box(1,19.5,22,2.2,1.1)+''.join(box(x,10.5,2.8,8,.8) for x in [4,10.6,17.2]))
glyph('pencil','M4,15L13.5,5.5L18.5,10.5L9,20L2.5,21.5ZM15,4L17,2Q18,1 19,2L22,5Q23,6 22,7L20,9Z')
glyph('paper',box(4,4,16,18,3)+box(8,4,8,3,1)+box(7,11,10,2,1)+box(7,16,7,2,1),'M9,5V2.5H15V5',2)
glyph('phone',box(5.45,2,13.1,20,3.25)+box(9.5,3.7,5,1.8,.9)+box(9,18.55,6,1.75,.87))
symbol('signal','M2.5,9Q12,.8 21.5,9M6,12.7Q12,7.5 18,12.7M9.4,16Q12,14 14.6,16',ring(12,19.5,1.7),2.85)
glyph('parcel','M3,6L12,2L21,6L12,10ZM2,8L11,12V22L2,17ZM13,12L16,10.6V14.5L19,13V9.3L22,8V17L13,22Z')

# Family
glyph('teddy','M4.5,10A4,4 0 1,1 10,5Q12,4.5 14,5A4,4 0 1,1 19.5,10C24,25 0,25 4.5,10Z'+ring(8.5,11,1.15)+ring(15.5,11,1.15)+ring(12,16,3.5)+'M10,15Q12,14 14,15Q12,19 10,15Z')
glyph('carousel','M12,2L14.7,8.4L22,9.2L16.5,14L18,21L12,17.5L6,21L7.5,14L2,9.2L9.3,8.4Z')
glyph('cat','M3.9,11L3.7,3.7L9,6.4Q12,5.4 15,6.4L20.3,3.7L20.1,11C23,24.3 1,24.3 3.9,11Z'+ring(8.2,11.8,1.3)+ring(15.8,11.8,1.3)+'M9.8,15H14.2L12,17.4Z')
glyph('tin','M4,6C4,1 20,1 20,6V18C20,23 4,23 4,18ZM6,6C6,4 18,4 18,6C18,8 6,8 6,6Z'+box(9,13,6,2,1))
symbol('ball',ring(12,12,9)+'M4,7Q13,9 17,19M7,19Q10,11 20,8',weight=2.2)
glyph('paw','M12,10C9,10 2,18 6,20Q8,21 12,19Q18,22 19,18C19,15 15,10 12,10Z'+ring(4.5,10,2.1)+ring(9,5.5,2.3)+ring(15,5.5,2.3)+ring(19.5,10,2.1))
glyph('bath','M2,12H22Q21,20 15,20H9Q3,20 2,12Z','M2,12H22M7,19L6,21M17,19L18,21M5,12V6Q5,1 10,5M9,7L12,4',2)

# Finance and gifts
glyph('gift',box(2,8,9,4,1.25)+box(13,8,9,4,1.25)+'M4,13.4H11V22H5Q4,22 4,21ZM13,13.4H20V21Q20,22 19,22H13Z','M12,8C0,8 8,-4 12,8C16,-4 24,8 12,8Z',2)
glyph('envelope',box(4.35,2.5,15.3,19,3)+'M5,6L12,9L19,6V8L12,11L5,8Z'+ring(12,14.5,2.65))
symbol('coins',ring(12,12,9)+'M8,8L12,12L16,8M8.5,13H15.5M12,12V17',weight=2.1)
glyph('card',box(1.75,4.75,20.5,14.5,2.7)+box(2.5,8,19,2.3,1.15)+box(4.5,14,6.2,2.1,1))
symbol('handshake','M3,13V6M21,13V6M3,7H8L12,9M21,7H15L9,11Q10,15 14,12L19,16M3,13L10,19Q12,21 14,19L21,13',weight=2.15)
glyph('question',''.join(ring(x,12,2.55) for x in [5,12,19]))
glyph('siren',box(2,19,20,3,1.5)+'M5,17V12A7,7 0 1,1 19,12V17Z','M12,2V1M4,6L2.5,4.5M20,6L21.5,4.5',2)
glyph('receipt','M4,2H20V22L16,20L12,22L8,20L4,22Z'+box(7,7,10,2,1)+box(7,12,7,2,1))
glyph('laptop','M3,16V6Q3,4 5,4H19Q21,4 21,6V16ZM10,7L6,10L10,13L11,11.5L9,10L11,8.5ZM14,7L13,8.5L15,10L13,11.5L14,13L18,10Z'+box(1,17.5,22,2.5,1.2))
glyph('briefcase',box(2.5,6.4,19,13.8,2.8)+'M3.4,10L10.8,12V11H13.2V12L20.6,10V12.2L13.2,14.2V15.2H10.8V14.2L3.4,12.2Z','M9,6.5V3.7H15V6.5',2.2)
glyph('trophy','M6,3H18V9Q18,16 12,16Q6,16 6,9Z','M7,5H2.5Q2.5,12 8,12M17,5H21.5Q21.5,12 16,12M12,15V21M8,21H16',2.1)
symbol('chart','M3,5V20H21M7,14L11,10L14,13L21,6M16,6H21V11',weight=2.5)
glyph('clover','M12,12C0,14 0,3 7,5C7,0 14,2 12,12C10,1 18,0 18,6C24,5 23,14 12,12C24,10 23,19 18,18C18,24 10,21 12,12C13,23 4,23 6,18C0,19 0,10 12,12Z')
glyph('reimburse','M18,10L14,14L12,12L9,15L14,20H5Q3,20 3,18V5Q3,3 5,3H16Q18,3 18,5Z'+box(6,7,9,2,1)+box(6,11,4,2,1),'M13,17L16,20L22,13',2.25)
symbol('interest','M5,19L19,5'+ring(7,7,2.6)+ring(17,17,2.6),weight=2.7)
glyph('parttime',ring(12,12,9.25)+'M10.8,5.4H13.2V11.3L17.3,14L16,16L10.8,12.7Z')
symbol('refund','M9,4L2.5,10L9,16M4,10H15C23,10 23,20 15,20H11',weight=2.95)
glyph('wallet','M2,8Q2,4 6,4H18V6H6Q4,6 4,8H22V20H5Q2,20 2,17Z'+box(14,12,7,4,2)+ring(16,14,1))
symbol('transfer','M3,8H20L15,3M21,16H4L9,21',weight=2.9)
symbol('income','M12,3V15M7,10L12,15L17,10M4,16V20H20V16',weight=2.85)


def render(name):
    lines, solid, width = SYMBOLS[name]
    body = []
    if lines:
        body.append(f'<path android:pathData="{lines}" android:strokeWidth="{width}" '
                    'android:strokeColor="#000000" android:strokeLineCap="round" android:strokeLineJoin="round"/>')
    if solid:
        body.append(f'<path android:pathData="{solid}" android:fillType="evenOdd" android:fillColor="#000000"/>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Generated by tools/redraw-category-icons.py -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
            '    ' + '\n    '.join(body) + '\n</vector>\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--out', type=Path, default=DEFAULT)
    dest = parser.parse_args().out
    dest.mkdir(parents=True, exist_ok=True)
    for key in SYMBOLS:
        (dest / f'cat_art_{key}.xml').write_text(render(key))
