package io.dataease.ai.scene.report;

import io.dataease.extensions.view.dto.ChartViewDTO;
import java.util.*;

/** Native desktop and mobile geometry; no generated HTML or model-supplied coordinates. */
final class AiReportLayout {
    private AiReportLayout(){}
    static Map<String,Object> screenRect(int index,int count,int columns){
        return screenRect(index,count,columns,0);
    }
    static Map<String,Object> screenSelectorRect(){
        return Map.of("adaptation","adaptation","left",16,"top",16,"width",1888,"height",112,"rotate",0,"opacity",1);
    }
    static Map<String,Object> screenRect(int index,int count,int columns,int header){
        if((header!=0&&header!=144)||count<1||count>24||index<0||index>=count||columns<1||columns>3)throw new IllegalArgumentException("invalid layout");
        int cols=Math.min(Math.max(columns,(count+7)/8),count), rows=(count+cols-1)/cols, gap=16;
        int w=(1920-gap*(cols+1))/cols,h=(1080-header-gap*(rows+1))/rows;
        return Map.of("adaptation","adaptation","left",gap+(index%cols)*(w+gap),
                "top",header+gap+(index/cols)*(h+gap),"width",w,"height",h,"rotate",0,"opacity",1);
    }
    static Map<String,Object> designedRect(io.dataease.api.ai.conversation.AiReportPlan.Position p,boolean screen,int header) {
        int width=screen?1920:1200, height=screen?1080-header:48*22;
        int top=screen?header:header*22;
        int left=p.x()*width/72, right=(p.x()+p.width())*width/72;
        int y=top+p.y()*height/48, bottom=top+(p.y()+p.height())*height/48;
        return Map.of("adaptation","adaptation","left",left+4,"top",y+4,
                "width",right-left-8,"height",bottom-y-8,"rotate",0,"opacity",1);
    }
    static void mobile(List<Map<String,Object>> components,Map<Long,ChartViewDTO> views){
        int y=1,indicator=0;
        for(var component:components){
            boolean kpi="indicator".equals(component.get("innerType"));
            boolean filter="VQuery".equals(component.get("component"));
            boolean heading="ScrollText".equals(component.get("component"));
            if(!kpi&&indicator!=0){y+=8;indicator=0;}
            int h=heading?4:kpi?8:filter?Math.max(6,((List<?>)component.get("propValue")).size()*4+3):14;
            int w=kpi?36:72,x=kpi?1+indicator*36:1;
            component.put("inMobile",true);component.put("mx",x);component.put("my",y);
            component.put("mSizeX",w);component.put("mSizeY",h);
            var mobileStyle=new LinkedHashMap<String,Object>();
            if(component.get("style") instanceof Map<?,?> style
                    && (heading||Boolean.TRUE.equals(style.get("borderActive")))) {
                style.forEach((key,value)->mobileStyle.put((String)key,value));
                if(heading)mobileStyle.put("fontSize",18);
            }
            mobileStyle.putAll(Map.of("adaptation","adaptation","left",(x-1)*5,"top",(y-1)*12,
                    "width",w*5,"height",h*12,"rotate",0,"opacity",1));
            component.put("mStyle",mobileStyle);
            component.put("mCommonBackground",component.get("commonBackground"));
            if(filter){
                @SuppressWarnings("unchecked")
                var conditions=(List<Map<String,Object>>)component.get("propValue");
                conditions.forEach(condition->{condition.put("mQueryConditionWidth",180);condition.put("mPlaceholder","请选择");});
            }
            var view=views.get(Long.parseLong((String)component.get("id")));
            if(view!=null){
                view.setCustomAttrMobile(view.getCustomAttr());
                if(filter){
                    var style=new LinkedHashMap<String,Object>(view.getCustomStyle());
                    @SuppressWarnings("unchecked")
                    var original=(Map<String,Object>)style.get("component");
                    var mobile=new LinkedHashMap<String,Object>(original);
                    mobile.put("layout","vertical");mobile.put("queryConditionWidth",180);
                    style.put("component",mobile);view.setCustomStyleMobile(style);
                }else view.setCustomStyleMobile(view.getCustomStyle());
            }
            if(kpi){if(++indicator==2){indicator=0;y+=h;}}
            else y+=h;
        }
    }
}
