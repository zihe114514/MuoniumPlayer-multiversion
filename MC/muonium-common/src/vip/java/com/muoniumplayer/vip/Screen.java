package com.muoniumplayer.vip;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.util.concurrent.*;

class Screen {
    static final Color BG=new Color(0x222326), CARD=new Color(0x35373b), FG=new Color(0xf3f3f3),
        SUB=new Color(0xd2d3d4), ACCENT=new Color(0x9bc8f3);
    private JFrame frame;
    private JPanel center,bar;
    private JTextArea detail;
    private JProgressBar progress;
    private volatile boolean cancel,locked;
    private volatile CompletableFuture<Integer> pending;
    private long last;
    private static Font font(int size,int weight){return new Font("Microsoft YaHei UI",weight,size);}
    private static JLabel label(String text,int size,Color color){
        JLabel l=new JLabel(text);
        l.putClientProperty("html.disable",true);
        l.setFont(font(size,Font.BOLD));
        l.setForeground(color);
        l.setAlignmentX(0);
        return l;
    }
    private JPanel panel(LayoutManager layout){
        var p=new JPanel(layout);
        p.setBackground(BG);
        return p;
    }
    private void init(){
        if(frame!=null)return;
        frame=new JFrame("MuoniumPlayer 自动更新");
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter(){
            @Override public void windowClosing(WindowEvent e){
                if(locked)return;
                cancel=true;
                if(pending!=null)pending.complete(-1);
            }
        });
        var main=panel(new BorderLayout(0,14));
        main.setBorder(new EmptyBorder(18,20,16,20));
        center=panel(null);
        center.setLayout(new BoxLayout(center,BoxLayout.Y_AXIS));
        main.add(center,BorderLayout.CENTER);
        bar=panel(new FlowLayout(FlowLayout.RIGHT,6,0));
        main.add(bar,BorderLayout.SOUTH);
        frame.setContentPane(main);
        frame.setResizable(false);
    }
    private void page(String name,String text){
        init();
        frame.getRootPane().setDefaultButton(null);
        center.removeAll();bar.removeAll();
        var title=label(name,17,FG);
        center.add(title);center.add(Box.createVerticalStrut(8));
        detail=new JTextArea(text);
        detail.setEditable(false);detail.setBackground(BG);detail.setForeground(SUB);
        detail.setLineWrap(true);detail.setWrapStyleWord(true);detail.setFont(font(14,0));
        detail.setCaretPosition(0);
        var scroll=new JScrollPane(detail);
        scroll.setBorder(null);scroll.setAlignmentX(0);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        int rows=Math.max(1,Math.min(6,text.lines().mapToInt(line->1+line.length()/30).sum()));
        scroll.setPreferredSize(new Dimension(416,rows*21+4));
        center.add(scroll);
    }
    private void layoutPage(){
        center.revalidate();bar.revalidate();
        frame.pack();
        if(!frame.isVisible()){
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        }
        frame.validate();frame.repaint();
    }
    private JButton button(String text,boolean primary,Runnable action){
        var b=new JButton(text);
        b.setFocusPainted(false);
        b.setBackground(primary?ACCENT:CARD);b.setForeground(primary?BG:FG);
        b.setFont(font(13,0));b.setBorder(new EmptyBorder(7,13,7,13));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e->action.run());bar.add(b);
        return b;
    }
    private int prompt(String name,String text,Runnable extra,String... options) throws Exception {
        var future=new CompletableFuture<Integer>();
        SwingUtilities.invokeAndWait(()->{
            cancel=false;locked=false;pending=future;
            page(name,text);
            extra.run();
            for(int i=options.length-1;i>=0;i--){
                int index=i;
                var b=button(options[i],i==0,()->future.complete(index));
                if(i==0)frame.getRootPane().setDefaultButton(b);
            }
            layoutPage();
        });
        try{return future.get(8,TimeUnit.MINUTES);}
        catch(TimeoutException e){return -1;}
        finally{pending=null;}
    }
    int ask(String name,String text,String... options) throws Exception {
        return prompt(name,text,()->{},options);
    }
    private void field(String name,JTextField f){
        var row=panel(new BorderLayout(12,0));
        JLabel l=label(name,14,SUB);l.setPreferredSize(new Dimension(54,30));
        row.add(l,BorderLayout.WEST);
        f.setFont(font(14,0));f.setBorder(new EmptyBorder(5,10,5,10));
        f.setBackground(CARD);f.setForeground(FG);f.setCaretColor(FG);
        row.add(f);row.setAlignmentX(0);row.setMaximumSize(new Dimension(2000,40));
        center.add(row);center.add(Box.createVerticalStrut(8));
    }
    private JCheckBox check(String label,boolean selected){
        var c=new JCheckBox(label,selected);
        c.setBackground(BG);c.setForeground(SUB);c.setFont(font(13,0));c.setFocusPainted(false);
        c.setAlignmentX(0);center.add(c);return c;
    }
    record Login(String qq,char[] password,boolean email,boolean keep,boolean consent){}
    private String lastQq="";
    private boolean keep=true,consent;
    Login login() throws Exception {
        boolean email=true;
        String error="";
        while(true){
            final boolean byMail=email;
            JTextField qq=new JTextField(lastQq);
            JPasswordField pw=new JPasswordField();
            JCheckBox[] flags=new JCheckBox[2];
            String hint=byMail?"正版玩家无需密码，请填写已绑定的 QQ 号。":"仅适用于设置过 IRC 密码的账号。";
            int action=prompt(byMail?"邮箱验证":"密码登录",error.isEmpty()?hint+"\n每个赞助 QQ 绑定一台下载设备，换机请联系管理员。":error,()->{
                field("QQ 号",qq);
                if(!byMail)field("密码",pw);
                flags[0]=check("记住登录",keep);
                flags[1]=check("允许发送设备识别摘要",consent);
                SwingUtilities.invokeLater(()->{
                    if(!byMail && !lastQq.isEmpty())pw.requestFocusInWindow();
                    else qq.requestFocusInWindow();
                });
            },byMail?"发送验证码":"登录",byMail?"密码登录":"邮箱验证","取消");
            Login[] result=new Login[1];
            SwingUtilities.invokeAndWait(()->{
                String value=qq.getText().strip().toLowerCase(java.util.Locale.ROOT);
                lastQq=value.endsWith("@qq.com")?value.substring(0,value.length()-7):value;
                keep=flags[0].isSelected();consent=flags[1].isSelected();
                if(action==0)result[0]=new Login(lastQq,pw.getPassword(),byMail,keep,consent);
                pw.setText("");
            });
            if(action==1){email=!email;error="";continue;}
            if(action!=0)return null;
            if(!lastQq.matches("[1-9]\\d{4,10}"))error="请输入正确的 QQ 号或 QQ 邮箱。";
            else if(!email && (result[0].password().length<8 || result[0].password().length>128))
                error="密码长度应为 8 至 128 位。正版玩家请选择邮箱验证。";
            else return result[0];
            java.util.Arrays.fill(result[0].password(),'\0');
        }
    }
    String card(String name,String error) throws Exception {
        var f=new JPasswordField();
        int action=prompt("兑换卡密","当前账号  "+name+"\n"+(error.isEmpty()?"卡密将兑换到此账号，请确认账号后提交。":error),()->{
            field("卡密",f);
            SwingUtilities.invokeLater(f::requestFocusInWindow);
        },"确认兑换","返回");
        String[] value=new String[1];
        SwingUtilities.invokeAndWait(()->{
            char[] raw=f.getPassword();
            if(action==0)value[0]=new String(raw).strip();
            java.util.Arrays.fill(raw,'\0');f.setText("");
        });
        return value[0];
    }
    String code(String qq,String error) throws Exception {
        JTextField f=new JTextField();
        String address=qq.substring(0,2)+"***"+qq.substring(qq.length()-2)+"@qq.com";
        String hint=error.isEmpty()?"请输入发送至 "+address+" 的六位验证码。":error;
        int action=prompt("输入验证码",hint,()->{
            field("验证码",f);
            SwingUtilities.invokeLater(f::requestFocusInWindow);
        },"验证","返回","取消");
        if(action==1)return "back";
        if(action!=0)return null;
        String[] value=new String[1];
        SwingUtilities.invokeAndWait(()->value[0]=f.getText().strip());
        return value[0];
    }
    void busy(String name,String text,boolean stop) throws Exception {
        SwingUtilities.invokeAndWait(()->{
            locked=!stop;cancel=false;last=0;
            page(name,text);
            progress=new JProgressBar(0,1000);
            progress.setForeground(ACCENT);progress.setBackground(CARD);
            progress.setAlignmentX(0);progress.setIndeterminate(true);
            progress.setBorderPainted(false);
            progress.setPreferredSize(new Dimension(416,6));
            progress.setMaximumSize(new Dimension(2000,6));center.add(progress);
            if(stop)button("取消下载",false,()->{cancel=true;detail.setText("正在取消…");});
            layoutPage();
        });
    }
    boolean progress(long n,long total,long ms){
        if(cancel)return false;
        if(ms-last>120 || n==total){
            last=ms;
            double speed=n*1000d/Math.max(1,ms);
            String t="%.1f / %.1f MB     %.1f MB/s     约 %.0f 秒".formatted(n/1e6,total/1e6,speed/1e6,(total-n)/Math.max(1,speed));
            SwingUtilities.invokeLater(()->{
                progress.setIndeterminate(false);progress.setValue((int)(1000*n/total));
                detail.setText(t);
            });
        }
        return true;
    }
    boolean cancelled(){return cancel;}
    void close(){if(frame!=null)SwingUtilities.invokeLater(frame::dispose);}
}
