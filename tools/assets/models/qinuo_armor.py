"""Independent bone-local units of Sky Armor. +Z is the front of the avatar."""
from qinuo_arsenal import Kit


def armor():
    units = {}

    def module(name):
        kit = Kit()
        units[name] = kit.parts
        return kit

    # Recessed arc reactor between two swept ceramic breastplates.
    kit = module("chest")
    b = kit.box
    b("frame","ribcage",(0,.2,0),(10,11.8,6.45),"carbon")
    b("frame","collar",(0,5.05,0),(10.8,1.58,7.25),"titanium")
    b("frame","girdle",(0,-4.9,0),(10.3,2.2,6.92),"slate")
    for side in (-1,1):
        b("hull","pectoral",(3.3*side,2.84,3.64),(4.8,3.3,2),"ceramic",(0,0,side*20))
        b("hull","hazard",(3.76*side,1.22,4.01),(3.9,.58,1.4),"orange",(0,0,side*20))
        b("hull","vent",(3.8*side,3.38,4.72),(2.25,.52,.26),"slate",(0,0,side*20))
        b("hull","hip",(4.5*side,-4.6,.34),(2.15,3.85,6.8),"ceramic",(0,0,side*12))
        for i in range(3):
            b("hull","lamella",(2.85*side,-.66-i*1.36,3.48),(2.48,1.1,1.04),"titanium",(0,0,side*17))
    b("reactor","socket",(0,1.85,3.93),(3.52,3.54,1.98),"rubber",(0,0,45))
    kit.ring("reactor","z",(0,1.85,4.98),1.56,.54,.62,"titanium",8)
    b("reactor","lens",(0,1.85,5.08),(1.94,1.94,.42),"glass",(0,0,45))
    b("reactor","star",(0,1.85,5.34),(1.23,1.23,.28),"plasma",(0,0,45))
    b("reactor","keel",(0,-2.34,3.68),(1.6,3.85,1.25),"ceramic")
    b("reactor","tab",(0,-4.8,3.78),(2.5,1.46,.87),"orange")

    # Crown, dark visor slit and twin swept aerials.
    b = module("mask").box
    b("helm","shell",(0,0,-.21),(9.82,9.38,9.62),"slate")
    b("helm","crown",(0,3.86,0),(10.2,2.14,10.1),"ceramic")
    b("helm","visor",(0,.79,4.84),(9.86,3.72,1.36),"rubber")
    b("helm","chin",(0,-2.8,4.96),(3.74,3.62,1.95),"titanium",(-12,0,0))
    b("helm","grille",(0,-2.52,6),(1.76,2.2,.42),"slate")
    for s in (-1,1):
        b("visor","brow",(s*2.49,2.44,5.19),(5.26,1.62,1.32),"ceramic",(0,0,s*13))
        b("visor","optic",(s*2.26,.66,5.59),(4.26,.88,.42),"glass",(0,0,s*13))
        b("visor","flare",(s*2.08,.72,5.85),(3.46,.29,.15),"plasma",(0,0,s*13))
        b("visor","cheek",(s*3.63,-2.35,4.7),(2.63,3.95,1.92),"ceramic",(0,0,-s*14))
        b("comms","ear",(s*5.23,.3,-.7),(1.52,5.35,4.49),"titanium")
        b("comms","fin",(s*5.64,3.43,.5),(.86,7.24,1.29),"orange",(19,0,-s*22))
    b("visor","crest",(0,2.75,5.98),(1.58,1.58,.6),"orange",(0,0,45))

    # Twin four-cell missile racks with rear exhausts and wraparound pauldrons.
    b = module("pod").box
    b("rack","bay",(0,0,0),(7.75,6.7,8.78),"slate")
    b("rack","mantle",(0,2.88,-.42),(8.36,2.26,9.9),"ceramic",(-8,0,0))
    b("rack","chevron",(0,1.94,4.53),(7.92,.76,.74),"orange")
    for s in (-1,1):
        b("rack","cheek",(s*3.84,-.6,-.14),(1.25,5.2,8.74),"ceramic",(0,0,s*9))
        b("rack","thruster",(s*1.79,-.79,-4.53),(2.44,3.52,.92),"titanium")
        b("rack","exhaust",(s*1.79,-.8,-5.09),(1.44,2.46,.36),"glass")
        for i in (-1,1):
            x,y=s*1.53,i*1.13-.72
            b("battery","cell",(x,y,4.58),(2.48,1.94,.46),"rubber")
            b("battery","missile",(x,y,4.93),(1.76,1.38,.38),"titanium")
            b("battery","cap",(x,y,5.19),(1.16,.82,.27),"hot")
    b = module("arm").box
    b("gauntlet","sleeve",(0,0,0),(5.84,7.76,5.94),"slate")
    b("gauntlet","fist",(0,-3.15,.44),(5.98,2.36,5.99),"carbon")
    b("gauntlet","bracer",(0,.85,2.95),(5.31,5.46,1.55),"ceramic")
    b("gauntlet","edge",(0,-1.98,.16),(6.16,.78,6.66),"orange")
    b("gauntlet","track",(0,.8,3.79),(2,4.38,.46),"rubber")
    b("gauntlet","runway",(0,.41,4.1),(.72,3.18,.24),"plasma")
    for s in (-1,1):
        b("gauntlet","rail",(s*2.96,.79,-.58),(1.25,5.67,3.68),"titanium",(-12,0,0))

    # Symmetric train of greaves, knees and directional vector nozzles.
    b = module("greave").box
    b("leg","strut",(0,0,0),(5.12,11.97,5.39),"slate")
    b("leg","cuff",(0,3.71,0),(5.48,2.72,5.78),"titanium")
    b("leg","shin",(0,-2.22,2.76),(4.81,6.1,1.89),"ceramic",(-8,0,0))
    b("leg","toe",(0,-4.69,1.27),(5.68,2.53,7.58),"carbon")
    b("leg","instep",(0,-3.83,3.67),(5.23,1.56,3.13),"ceramic",(-15,0,0))
    b("leg","knee",(0,1.36,3.46),(4.38,3.69,2.16),"ceramic",(12,0,0))
    b("leg","stripe",(0,1.36,4.61),(3.98,.85,.47),"orange",(12,0,0))
    b("leg","reactor",(0,-1.2,-3.02),(3.86,5.44,1.6),"titanium")
    b("leg","jet",(0,-3.72,-3.58),(2.96,1.59,1.07),"glass")
    b = module("booster").box
    b("drive","spar",(0,.1,0),(3.96,15.9,3.92),"slate")
    b("drive","shell",(0,2.52,0),(4.48,11.39,4.45),"ceramic")
    b("drive","fin",(0,9.07,-.5),(2.85,4.31,2.82),"titanium")
    b("drive","stripe",(0,5.48,.1),(4.69,.98,4.66),"orange")
    b("drive","turbine",(0,-5.48,0),(4.82,4.71,4.76),"titanium")
    b("drive","nozzle",(0,-7.85,0),(3.58,1.82,3.78),"glass")
    b("drive","plume",(0,-9.12,0),(2.16,2.78,2.45),"plasma")
    for z in (-1,1):
        b("drive","slot",(0,1.07,z*2.27),(1.53,6.25,.43),"rubber")
        b("drive","light",(0,.6,z*2.5),(.59,4.25,.27),"plasma")
    return units
