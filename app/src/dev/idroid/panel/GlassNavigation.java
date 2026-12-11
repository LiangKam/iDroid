// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Dialog;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Small floating window above the guest surface. All coordinates for controls are in dp. */
final class GlassNavigation {
    final MainActivity a;
    final FrameLayout root;
    final PanelView panel;
    Dialog dialog;
    boolean restarting;
    GlassNavigation(MainActivity a, FrameLayout root, PanelView panel) {
        this.a=a; this.root=root; this.panel=panel;
    }
    int dp(float x){return Math.round(x*a.getResources().getDisplayMetrics().density);}
    GradientDrawable glass(float r,int top,int bottom){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{top,bottom});
        g.setCornerRadius(dp(r)); g.setStroke(dp(1),0x88ffffff); return g;
    }
    void close(){if(dialog!=null){dialog.dismiss(); dialog=null;}}
    LinearLayout row(LinearLayout parent){
        LinearLayout r=new LinearLayout(a);r.setGravity(Gravity.CENTER);parent.addView(r);return r;
    }
    LinearLayout.LayoutParams tileLayout(){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(76),dp(52));
        lp.setMargins(dp(4),dp(4),dp(4),dp(4));return lp;
    }
    ImageButton button(LinearLayout row,int res,int label,Runnable action,boolean tile){
        ImageButton b=new ImageButton(a);b.setContentDescription(a.getString(label));b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66ffffff),
                tile?glass(17,0x558f99a8,0x50293442):null,glass(26,-1,-1)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(48));lp.setMargins(dp(2),0,dp(2),0);
        row.addView(b,tile?tileLayout():lp);b.setOnClickListener(v->action.run());return b;
    }
    void guestPage(char page){
        close();if(!Installer.settings(a,(byte)page))
            Toast.makeText(a,R.string.nav_unavailable,Toast.LENGTH_SHORT).show();
    }
    ImageButton gestureButton(LinearLayout row,int icon,int label,PanelView.Gesture gesture){
        return button(row,icon,label,()->{close();panel.gesture(gesture);},false);
    }
    String network(){
        android.net.ConnectivityManager cm=a.getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities n=cm.getNetworkCapabilities(cm.getActiveNetwork());
        if(n==null)return a.getString(R.string.nav_offline);
        String transport=n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)?"Wi-Fi":n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)?a.getString(R.string.nav_mobile):n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)?"Ethernet":a.getString(R.string.nav_network);
        if(n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN))transport+=" · VPN";
        return transport+" · "+a.getString(n.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)?R.string.nav_online:R.string.nav_limited);
    }
    void launch(Intent i){close();try{a.startActivity(i);}catch(ActivityNotFoundException ex){
        Toast.makeText(a,R.string.nav_unavailable,Toast.LENGTH_SHORT).show();
    }}
    void open(View anchor,boolean settings){
        if(restarting)return;
        close();
        Dialog d=new Dialog(a);dialog=d; d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setGravity(Gravity.CENTER);
        int pad=dp(settings?12:4);box.setPadding(pad,pad,pad,pad);
        LinearLayout r=row(box);
        button(r,R.drawable.nav_back,R.string.quick_back,()->{if(settings)open(anchor,false);else{close();panel.quickSwipe(false);}},false);
        if(!settings){
            button(r,R.drawable.nav_home,R.string.quick_home,()->{close();panel.quickSwipe(true);},false);
            button(r,R.drawable.nav_settings,R.string.settings_title,()->open(anchor,true),false);
            r=row(box);
            button(r,R.drawable.nav_assist,R.string.nav_enable_assist,()->guestPage('E'),false);
            gestureButton(r,R.drawable.nav_apps,R.string.nav_apps,PanelView.Gesture.SWITCHER);
            ImageButton control=gestureButton(r,R.drawable.nav_control,R.string.nav_control,PanelView.Gesture.CONTROL_CENTER);
            control.setTooltipText(a.getString(R.string.nav_control_hint));
            control.setOnLongClickListener(v->{close();panel.gesture(PanelView.Gesture.NOTIFICATIONS);return true;});
        }else{
            r.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);
            TextView net=new TextView(a);net.setTextColor(-1);net.setTextSize(12);net.setMaxLines(2);net.setIncludeFontPadding(false);net.setText("Android · "+network());r.addView(net);
            net.postDelayed(new Runnable(){public void run(){if(net.isShown() && net.isAttachedToWindow()){net.setText("Android · "+network());net.postDelayed(this,2000);}}},2000);
            r=row(box);
            button(r,R.drawable.nav_wifi,R.string.nav_wifi,()->guestPage('W'),true);
            button(r,R.drawable.nav_location,R.string.nav_location,()->guestPage('L'),true);
            Switch mic=new Switch(new ContextThemeWrapper(a,android.R.style.Theme_Material));
            mic.setText(R.string.mic_input);
            mic.setTextColor(Color.WHITE);
            mic.setTextSize(13);
            mic.setChecked(MicLink.enabled(a));
            mic.setOnClickListener(v->{close();MicLink.toggle(a,mic.isChecked());});
            row(box).addView(mic,new LinearLayout.LayoutParams(dp(163),dp(44)));
            r=row(box);
            button(r,R.drawable.clip_send,R.string.clip_send,()->{GuestClipboard.copy(a,true);close();},true);
            button(r,R.drawable.clip_get,R.string.clip_get,()->{GuestClipboard.copy(a,false);close();},true);
            SeekBar slider=new SeekBar(new ContextThemeWrapper(a,android.R.style.Theme_Material));
            Switch follow=WindowBrightness.controls(a,d.getWindow(),slider);
            follow.setTextColor(Color.WHITE);
            follow.setTextSize(13);
            follow.setSwitchPadding(dp(6));
            row(box).addView(follow,new LinearLayout.LayoutParams(dp(163),dp(44)));
            LinearLayout brightness=row(box);
            button(brightness,R.drawable.nav_sun,R.string.nav_brightness,()->{
                if(!follow.isChecked()) follow.performClick();
            },false);
            brightness.addView(slider,new LinearLayout.LayoutParams(dp(114),dp(48)));
            LinearLayout bottom=row(box);
            button(bottom,R.drawable.nav_switch,R.string.nav_switch,()->launch(new Intent(a,SettingsActivity.class)),true);
            bottom.addView(new HoldPower(),tileLayout());
        }
        d.setContentView(box); Window w=d.getWindow();
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setBackgroundDrawable(glass(settings?25:30,0xcf525967,0xdd20232b));
        if(Build.VERSION.SDK_INT>=31)w.setBackgroundBlurRadius(dp(22));
        int[] xy=new int[2];anchor.getLocationOnScreen(xy);
        int width=Math.min(root.getWidth(),dp(settings?206:164));
        box.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        int height=box.getMeasuredHeight();
        w.setGravity(Gravity.TOP|Gravity.LEFT);WindowManager.LayoutParams lp=w.getAttributes();
        lp.width=width;lp.height=height;lp.x=Math.max(0,Math.min(xy[0],root.getWidth()-width));
        lp.y=Math.max(0,Math.min(xy[1],root.getHeight()-height));w.setAttributes(lp);
        w.getDecorView().setSystemUiVisibility(a.getWindow().getDecorView().getSystemUiVisibility());
        anchor.setVisibility(View.INVISIBLE);
        d.setOnDismissListener(ignored->{if(dialog==null || dialog==d)anchor.setVisibility(View.VISIBLE);});
        d.setCanceledOnTouchOutside(true);d.show();
    }
    // 只重启当前客体。复用切系统时等待旧面板退出的逻辑，避免连回旧进程。
    void restart(){
        if(restarting)return;restarting=true;close();
        Context app=a.getApplicationContext();
        new Thread(()->{Kernel.switchTo(app,Device.current(app));a.runOnUiThread(()->{
            if(!a.isFinishing()&&!a.isDestroyed())a.recreate();
        });},"restart guest").start();
    }
    final class HoldPower extends ImageView {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG); long since;
        final Runnable fire=()->{if(since!=0 && isShown()){cancel();performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);restart();}};
        HoldPower(){super(a);setContentDescription(a.getString(R.string.nav_restart));setScaleType(ScaleType.CENTER);
            setBackground(glass(17,0x666f4248,0x60382026));setImageResource(R.drawable.nav_restart);setColorFilter(0xffff827c);setFocusable(true);}
        void cancel(){since=0;removeCallbacks(fire);invalidate();}
        @Override protected void onDetachedFromWindow(){cancel();super.onDetachedFromWindow();}
        @Override public boolean onTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:since=SystemClock.uptimeMillis();postDelayed(fire,1500);invalidate();return true;
                case MotionEvent.ACTION_MOVE:if(e.getX()<0||e.getY()<0||e.getX()>=getWidth()||e.getY()>=getHeight())cancel();return true;
                default:cancel();return true;
            }
        }
        @Override protected void onDraw(Canvas c){super.onDraw(c);
            float radius=dp(19),cx=getWidth()/2f,cy=getHeight()/2f;paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(0x75ffa9a4);
            c.drawArc(cx-radius,cy-radius,cx+radius,cy+radius,0,360,false,paint);
            if(since!=0){paint.setColor(0xffff766e);c.drawArc(cx-radius,cy-radius,cx+radius,cy+radius,-90,
                Math.min(360,(SystemClock.uptimeMillis()-since)*360f/1500),false,paint);postInvalidateOnAnimation();}
        }
    }
}
