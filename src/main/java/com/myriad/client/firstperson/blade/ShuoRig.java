package com.myriad.client.firstperson.blade;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import static com.myriad.network.payload.ShuoViewPayload.*;

/** Actual exported grip/throat coordinates, in camera blocks. No independent blade offsets. */
public final class ShuoRig {
    public static final float WEAPON_LENGTH=1.55f,WEAPON_WIDTH=1.14f,MODEL_GRIP_TO_MOUTH=14f/64,MODEL_GRIP_TO_TIP=73.8f/64;
    public static final float MODEL_SHEATH_LENGTH=63.25f/64;
    public static final float HAND_GRIP_RAISE=.11f,SUPPORT_GRIP_OFFSET=.275f;
    public static final float GRIP_TO_MOUTH=MODEL_GRIP_TO_MOUTH*WEAPON_LENGTH,
        EXTRACT=(MODEL_GRIP_TO_TIP-MODEL_GRIP_TO_MOUTH+.07f)*WEAPON_LENGTH;
    private static final Vector3f READY=v(.46f,-.71f,-1.15f),READY_AXIS=v(.16f,.925f,-.345f).normalize();
    public static final float ARM_LENGTH=1.06f;
    private static final float MAIN_WIDTH=1.00f,SUPPORT_WIDTH=.86f;
    // Grip frame is independent of the user's 180-degree item-facing correction.
    // Rotating the item must not flip the skin hand or alter its grip anchor.
    private static final Vector3f READY_EDGE=v(-.58f,0,-.815f).normalize(),SHEATH_EDGE=v(.20f,0,-.98f).normalize();
    private ShuoRig(){}
    public record Frame(Vector3f palm,Vector3f axis,Vector3f edge,Vector3f mouth,Vector3f sheathAxis,float flash,int action,float slashProgress){}
    public static boolean showSupportHand(Frame f,boolean drawn){
        // During extraction the blade and scabbard still share their longitudinal axis.
        return !drawn || f.action==SHEATHE || f.action!=CANCEL && f.axis.dot(f.sheathAxis)>.98f;
    }
    public static boolean showMainHand(Frame f,boolean drawn){return drawn||switch(f.action){
        case DRAW,BASIC_RISE,BASIC_SWEEP,BASIC_RETURN,FLASH,CUT_LEFT,CUT_RIGHT,CUT_DOWN,GUARD,COUNTER,RIPOSTE -> true;
        default -> false;
    };}
    private static Vector3f v(float x,float y,float z){return new Vector3f(x,y,z);}
    public static float ease(double x){float t=(float)Math.clamp(x,0,1);return t*t*(3-2*t);}
    private static Vector3f mix(Vector3f a,Vector3f b,double t){return new Vector3f(a).lerp(b,ease(t));}
    // Radius fitted to the exported curved edge, in camera blocks at its fixed display scale.
    // Rotation about this centre starts tangent to the throat and feeds the curved tip through it.
    private static final float DRAW_RADIUS = (MODEL_GRIP_TO_TIP-MODEL_GRIP_TO_MOUTH)*WEAPON_LENGTH
            / (float)Math.toRadians(7.5);
    private static final Vector3f DOCK=v(-.56f,-.49f,-1.28f);
    private static final Vector3f SHEATH_PULL=v(.135f,.065f,.52f);
    // Rotate the closed pair together before the tip leaves the throat.
    private static Vector3f shaft(float pull) {
        return mix(v(-.947f,-.315f,.062f),v(-.11f,-.986f,.12f),pull).normalize();
    }
    private record Passage(Vector3f palm,Vector3f axis,Vector3f edge) {}
    private static Passage passage(Vector3f mouth,Vector3f sheath,float distance) {
        var across=new Vector3f(SHEATH_EDGE).fma(-SHEATH_EDGE.dot(sheath),sheath).normalize().negate();
        float sin=distance/DRAW_RADIUS, cos=(float)Math.sqrt(1-sin*sin);
        var axis=new Vector3f(sheath).mul(cos).fma(-sin,across);
        var edge=new Vector3f(across).mul(-cos).fma(-sin,sheath);
        var root=new Vector3f(mouth).fma(-distance,sheath).fma(distance*sin/(1+cos),across);
        return new Passage(root.fma(-GRIP_TO_MOUTH,axis),axis,edge);
    }

    static Frame guided(int action,float fraction) {
        var mouth=new Vector3f(DOCK).fma(fraction,SHEATH_PULL);
        var shaft=shaft(fraction);
        var blade=passage(mouth,shaft,EXTRACT*fraction);
        return new Frame(blade.palm,blade.axis,blade.edge,mouth,shaft,0,action,-1);
    }
    static float guidedFraction(Frame frame) {
        return Math.clamp(new Vector3f(frame.mouth).sub(DOCK).dot(SHEATH_PULL)/SHEATH_PULL.lengthSquared(),0,1);
    }

    public static Frame frame(int action,double p,boolean drawn){
        if(action==RIPOSTE){
            // One uninterrupted movement from the guard, through the cut, back to the throat.
            var pose=p<.58 ? frame(CUT_LEFT,p/.58,false) : frame(SHEATHE,(p-.58)/.42,true);
            return new Frame(pose.palm,pose.axis,pose.edge,pose.mouth,pose.sheathAxis,pose.flash,RIPOSTE,pose.slashProgress);
        }
        var mouth=new Vector3f(DOCK);
        boolean drawing=!drawn && (action==DRAW || action==FLASH || action==CUT_LEFT ||
                action==CUT_RIGHT || action==CUT_DOWN || action==MOON_FIRST);
        float pull=action==SHEATHE?1-ease((p-.35)/.45):drawing?ease(p/.32):drawn?1:0;
        mouth.fma(pull,SHEATH_PULL);
        var sheath=shaft(pull);
        if (!drawn && action==CHARGE) sheath=shaft(.35f*ease(p));
        var exit=passage(mouth,sheath,EXTRACT);
        if ((drawing && p<=.32) || (action==SHEATHE && p>=.35)) return guided(action,pull);
        var closed=new Vector3f(mouth).fma(-GRIP_TO_MOUTH,sheath);
        var ready=new Vector3f(READY);var readyAxis=new Vector3f(READY_AXIS);
        Vector3f palm=drawn?new Vector3f(ready):new Vector3f(closed),axis=drawn?new Vector3f(readyAxis):new Vector3f(sheath),edge=drawn?new Vector3f(READY_EDGE):new Vector3f(SHEATH_EDGE);
        float flash=0,slashProgress=-1;
        if(action==CHARGE){
            mouth.y+=.035f*ease(p);palm=drawn?mix(ready,v(.28f,-.42f,-1.02f),p):new Vector3f(mouth).fma(-GRIP_TO_MOUTH-.045f*ease(p),sheath);
        }else if(action==SHEATHE){
            // Turn beside the mouth first. Approach the opening only after the tip points down it.
            var beside=new Vector3f(exit.palm).add(.34f,.10f,-.30f);
            palm=p<.15?mix(ready,beside,p/.15):mix(beside,exit.palm,(p-.15)/.20);
            axis=mix(readyAxis,exit.axis,p/.15).normalize();
            edge=mix(READY_EDGE,exit.edge,p/.15);
        }else if(action==GUARD||action==COUNTER){
            float g=ease(p/.18)*(1-ease((p-.82)/.18));
            if(!drawn){
                // Draw a third of the blade along its curved passage.
                mouth=mix(mouth,v(.70f,-.09f,-1.32f),g);
                sheath=mix(sheath,v(-.999f,.035f,.025f).normalize(),g).normalize();
                var guard=passage(mouth,sheath,EXTRACT*.32f*g);
                axis=guard.axis;palm=guard.palm;edge=guard.edge;
            }else palm=mix(ready,v(.24f,-.40f,-.98f),g);
            flash=action==COUNTER?g:0;
        }else if(action==BASIC_RISE||action==BASIC_SWEEP||action==BASIC_RETURN){
            // A short anticipation, committed cut, then a separate relaxed recovery.
            // Actual item +X is reversed by blade(), so -edge follows the cutting direction.
            boolean rise=action==BASIC_RISE;
            // In the sweep the outer third passes through the sight line while the hilt stays below it.
            var begin=rise?v(-.42f,-.62f,-1.42f):v(.43f,-.32f,-1.47f);
            var end=rise?v(.48f,-.14f,-1.44f):v(.03f,-.35f,-1.68f);
            var beginAxis=rise?v(-.67f,.23f,-.40f).normalize():v(.38f,.19f,-.90f).normalize();
            var endAxis=rise?v(.45f,.76f,-.36f).normalize():v(-.54f,.22f,-.815f).normalize();
            if(action==BASIC_RETURN){
                begin=v(-.30f,-.47f,-1.49f);end=v(.56f,-.32f,-1.35f);
                beginAxis=v(-.64f,.11f,-.76f).normalize();endAxis=v(.52f,.39f,-.76f).normalize();
            }
            var cutEdge=new Vector3f(begin).sub(end).normalize();
            if(p<.18){palm=mix(ready,begin,p/.18);axis=mix(readyAxis,beginAxis,p/.18).normalize();edge=mix(READY_EDGE,cutEdge,p/.18);}
            else if(p<.60){double t=(p-.18)/.42;palm=mix(begin,end,t);axis=mix(beginAxis,endAxis,t).normalize();edge=new Vector3f(cutEdge);}
            else {
                double t=(p-.60)/.40;
                var coast=action==BASIC_RETURN?v(.60f,-.36f,-1.38f):rise?v(.55f,-.09f,-1.51f):v(-.045f,-.39f,-1.71f);
                var low=v(.46f,-.77f,-1.36f);
                palm=t<.20?mix(end,coast,t/.20):t<.64?mix(coast,low,(t-.20)/.44):mix(low,ready,(t-.64)/.36);
                double uncoil=rise?t:(t-.20)/.80;
                axis=mix(endAxis,readyAxis,uncoil).normalize();edge=mix(cutEdge,READY_EDGE,uncoil);
            }
            slashProgress=(float)((p-.18)/.52);flash=slashProgress>0&&slashProgress<1?(float)Math.sin(Math.PI*slashProgress):0;
        }else if(moonCut(action)){
            var left=v(-.31f,-.36f,-1.24f);var right=v(.52f,-.35f,-1.22f);
            var leftAxis=v(-.75f,.38f,-.42f).normalize();var rightAxis=v(.75f,.50f,-.45f).normalize();
            boolean finish=action==MOON_THIRD, wide=action==RETURNING_MOON;
            boolean extracting=action==MOON_FIRST&&!drawn;
            var from=extracting?exit.palm:action==MOON_SECOND?left:finish?right:ready;
            var to=finish?v(.16f,-.60f,-1.22f):action==MOON_SECOND?right:wide?v(-.48f,-.50f,-1.30f):left;
            var startAxis=extracting?exit.axis:action==MOON_SECOND?leftAxis:finish?rightAxis:readyAxis;
            var endAxis=finish?v(-.22f,-.62f,-.75f).normalize():action==MOON_SECOND?rightAxis:leftAxis;
            double clear=extracting?.32:0;
            double sweep=ease((p-clear)/(.60-clear));
            palm=mix(from,to,sweep);axis=mix(startAxis,endAxis,sweep).normalize();
            var cutEdge=new Vector3f(from).sub(to).normalize();
            edge=extracting?mix(exit.edge,cutEdge,(p-clear)/.14):cutEdge;
            flash=p<.65?(float)Math.sin(Math.PI*(p-clear)/(.65-clear)):0;
        }else if(action==PURSUIT){
            palm=mix(ready,v(.44f,-.62f,-1.12f),.8);axis=v(.36f,.78f,-.50f).normalize();
        }else if (action == DRAW && drawn) {
            var raised = v(.59f,-.47f,-1.09f);
            var raisedAxis = v(.29f,.64f,-.71f).normalize();
            var end = v(-.29f,-.68f,-1.42f);
            var endAxis = v(-.61f,.13f,-.78f).normalize();
            var cutEdge = new Vector3f(raised).sub(end).normalize();
            if (p < .14) {
                palm = mix(ready, raised, p / .14);
                axis = mix(readyAxis, raisedAxis, p / .14).normalize();
                edge = mix(READY_EDGE, cutEdge, p / .14);
            } else if (p < .52) {
                palm = mix(raised, end, (p - .14) / .38);
                axis = mix(raisedAxis, endAxis, (p - .14) / .38).normalize();
                edge = cutEdge;
            } else {
                var low = v(.12f,-.80f,-1.32f);
                palm = p < .78 ? mix(end, low, (p - .52) / .26) : mix(low, ready, (p - .78) / .22);
                axis = mix(endAxis, readyAxis, (p - .52) / .48).normalize();
                edge = mix(cutEdge, READY_EDGE, (p - .52) / .48);
            }
            slashProgress = (float)Math.clamp((p - .14) / .38, 0, 1);
            flash = (float)Math.sin(Math.PI * slashProgress);
        }else if(action==DRAW||action==FLASH||action==CUT_LEFT||action==CUT_RIGHT||action==CUT_DOWN){
            double extract=drawn?0:.32;
            double t=(p-extract)/(1-extract);boolean reverse=action==CUT_RIGHT;
            var launch=drawn?new Vector3f(ready):exit.palm;
            var finish=action==CUT_DOWN?v(-.12f,-.64f,-1.06f):v(reverse?.46f:-.34f,-.50f,-1.14f);
            var bladeEnd=action==CUT_DOWN?v(-.15f,-.65f,-.75f):v(reverse?.70f:-.70f,-.30f,-.65f);
            if(t<.52){
                palm=mix(launch,finish,t/.52);axis=mix(drawn?readyAxis:exit.axis,bladeEnd,t/.52).normalize();
                edge=mix(drawn?READY_EDGE:exit.edge,new Vector3f(finish).sub(launch).normalize(),t/.22);
            }else {
                double returning=(t-.52)/.48;
                if (action==DRAW) {
                    var coast=v(-.43f,-.59f,-1.26f);
                    var low=v(.09f,-.78f,-1.31f);
                    palm=returning<.22?mix(finish,coast,returning/.22):returning<.67?
                            mix(coast,low,(returning-.22)/.45):mix(low,ready,(returning-.67)/.33);
                } else palm=mix(finish,ready,returning);
                axis=mix(bladeEnd,readyAxis,(t-.52)/.48).normalize();
                edge=mix(new Vector3f(finish).sub(launch).normalize(),READY_EDGE,(t-.52)/.48);}
            flash=t<.66?(float)Math.sin(Math.PI*Math.clamp(t/.66,0,1)):0;
            if(action==DRAW)slashProgress=(float)Math.clamp(t/.66,0,1);
        }else if(action==RETREAT){palm.add(0,-.06f*(float)Math.sin(Math.PI*p),.04f);}
        return new Frame(palm,axis,edge,mouth,sheath,Math.max(0,flash),action,slashProgress);
    }
    public static Matrix4f basis(Vector3f origin,Vector3f axis,Vector3f edge,boolean mirrored){
        var y=new Vector3f(axis).normalize();var x=new Vector3f(edge).fma(-edge.dot(y),y);
        if(x.lengthSquared()<1E-6)x.set(0,1,0).fma(-y.y,y);
        x.normalize();var z=new Vector3f(x).cross(y).normalize();
        // Reflection of position and two basis axes preserves positive handedness and culling.
        // Reverse thickness Z rather than X to preserve the mirrored grip frame.
        var p=new Vector3f(origin);if(mirrored){p.x=-p.x;y.x=-y.x;x.x=-x.x;z.set(z.x,-z.y,-z.z);}
        return new Matrix4f().setColumn(0,new Vector4f(x,0)).setColumn(1,new Vector4f(y,0))
                .setColumn(2,new Vector4f(z,0)).setColumn(3,new Vector4f(p,1));
    }
    // Turn both fitted items about their own long axis: shaft and anchors stay
    // fixed, and the curved blade still slides into the matching hollow sheath.
    static float occupiedOffset(Frame f,boolean mirror) {
        float docked=ease((f.axis().dot(f.sheathAxis())-.25f)/.72f);
        return (mirror?-1:1)*(-1.16f*f.mouth().x+.08f)*docked;
    }
    public static Matrix4f blade(Frame f,boolean mirror){return basis(f.palm,f.axis,f.edge,mirror).rotateY((float)Math.PI).scale(WEAPON_WIDTH,WEAPON_LENGTH,WEAPON_WIDTH);}
    public static Matrix4f sheath(Frame f,boolean mirror){return basis(f.mouth,f.sheathAxis,SHEATH_EDGE,mirror).rotateY((float)Math.PI).scale(WEAPON_WIDTH,WEAPON_LENGTH,WEAPON_WIDTH);}
    public static Matrix4f occupiedHand(Frame f,boolean mirror){
        var normal=hand(f,false,mirror);
        var seated=new Vector3f(f.mouth).fma(-GRIP_TO_MOUTH,f.sheathAxis);
        float weight=(1-ease((f.palm.distance(seated)-EXTRACT)/.45f))*ease((f.axis.dot(f.sheathAxis)-.70f)/.30f);
        if(weight<=0)return normal;
        // While the hilt is docked the arm reaches in from the lower outer side.
        // Rotate about the real palm so drawing the blade can release this wrist pose continuously.
        var palm=normal.getTranslation(new Vector3f());
        var closed=basis(new Vector3f(),v(-.62f,.78f,-.06f),v(.78f,.62f,0),mirror);
        var rotation=normal.getUnnormalizedRotation(new Quaternionf()).slerp(closed.getNormalizedRotation(new Quaternionf()),weight);
        return new Matrix4f().translation(palm).rotate(rotation).scale(MAIN_WIDTH,ARM_LENGTH,MAIN_WIDTH);
    }
    public static Matrix4f hand(Frame f,boolean off,boolean mirror){
        // Item-only scale: never stretch or bloat the player's fist/skin with the weapon.
        if(off)return basis(new Vector3f(f.mouth).fma(SUPPORT_GRIP_OFFSET,f.sheathAxis),v(.04f,.66f,-.75f),v(.11f,.986f,-.12f),mirror).scale(SUPPORT_WIDTH,ARM_LENGTH,SUPPORT_WIDTH);
            // Lift the grasp towards the guard. Skin +Y is wrist-to-fingers,
            // not the blade shaft: permute the grip axes so the forearm reaches
            // forwards from the camera, with a small natural upward wrist tilt.
            // All rotations are about the actual raised palm, never the shoulder.
        var hand=basis(f.palm,f.axis,f.edge,mirror).translate(0,HAND_GRIP_RAISE,0)
                .rotateZ(-(float)Math.PI/2).rotateY(-(float)Math.PI/2).rotateX(.22f);
        float atRest=ease(1-f.palm.distance(READY)/.28f)*ease((f.axis.dot(READY_AXIS)-.7f)/.3f);
        if(atRest>0){
            var resting=basis(new Vector3f(),v(-.32f,.60f,-.73f),READY_AXIS,mirror);
            var rotation=hand.getNormalizedRotation(new Quaternionf()).slerp(resting.getNormalizedRotation(new Quaternionf()),atRest);
            hand.translationRotate(hand.getTranslation(new Vector3f()),rotation);
        }
        return hand.scale(MAIN_WIDTH,ARM_LENGTH,MAIN_WIDTH);
    }
}
