// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3), subject to LICENSE
package com.venus.switchtoios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Switch to iOS 主入口（仅包含透明弹窗，无常驻界面）。
 *
 * <p>适用于已部署双启动方案的小米 11（代号 {@code venus}）：
 * 默认 A 槽（slot 0）运行 Android / HyperOS，B 槽（slot 1）刷入 HackiOS UEFI 双启动菜单。
 *
 * <p>执行流程：
 * <ol>
 *   <li>后台执行 {@code su -c id} 检测当前是否具备 Root 权限（兼容 Magisk / KernelSU / APatch）。</li>
 *   <li>若未获授权，提示前往 Root 管理器授权后完全退出进程。</li>
 *   <li>若已获授权，弹出二次确认框，用户确认后调用 {@code bootctl} 切换活动槽位至 B 槽并立即重启。</li>
 * </ol>
 */
public class MainActivity extends Activity {

    /** 封装一次 {@code su} 子进程调用的退出码与合并后的标准输出/错误输出。 */
    private static class ExecResult {
        final int code;
        final String output;

        ExecResult(int code, String output) {
            this.code = code;
            this.output = output;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        checkRootAndPrompt();
    }

    /**
     * 在工作线程中探测 Root 权限，避免主线程等待 Root 管理器弹窗时触发 ANR。
     */
    private void checkRootAndPrompt() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ExecResult res = runSu("id");
                // 同时检查退出码与 uid=0，防止部分管理器返回非 root shell
                final boolean hasRoot = (res.code == 0 && res.output.contains("uid=0"));
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (!hasRoot) {
                            showNoRootDialog();
                        } else {
                            showConfirmDialog();
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * 彻底移除任务卡片并终止当前进程。
     *
     * <p>用户在 Root 管理器（如 KernelSU / Magisk）中首次放行权限后，
     * 若旧进程仍残留在后台，部分环境会沿用之前的无权限上下文；
     * 主动结束自身进程可确保下次打开立即拿到最新 Root 授权状态。
     */
    private void exitApp() {
        finishAndRemoveTask();
        android.os.Process.killProcess(android.os.Process.myPid());
        System.exit(0);
    }

    /** 未获取到 Root 权限时的提示弹窗。 */
    private void showNoRootDialog() {
        new AlertDialog.Builder(this)
                .setTitle("需要 Root 权限")
                .setMessage("未获取到 Root 权限，请先在您的 Root 管理器中为「Switch to iOS」授予 Root 权限后重新打开。")
                .setCancelable(true)
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        exitApp();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        exitApp();
                    }
                })
                .show();
    }

    /** 已获取 Root 权限时的二次确认弹窗，防止误触直接重启。 */
    private void showConfirmDialog() {
        new AlertDialog.Builder(this)
                .setTitle("切换到 iOS 27")
                .setMessage("确认将活动槽位切换至 B 槽并立即重启进入双启动菜单吗？")
                .setCancelable(true)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        exitApp();
                    }
                })
                .setPositiveButton("立即重启", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        performSwitchAndReboot();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        exitApp();
                    }
                })
                .show();
    }

    /**
     * 切换 A/B 活动槽位至 B 槽（slot 1）并触发系统重启。
     *
     * <p>说明：
     * <ul>
     *   <li>优先使用 {@code /vendor/bin/bootctl}（小米 11 MIUI/HyperOS 的默认位置，部分 su 环境 PATH 未包含 {@code /vendor/bin}），找不到时回退到 PATH 中的 {@code bootctl}。</li>
     *   <li>切槽失败时直接 {@code exit $?} 中止，避免在未切槽的情况下无意义重启。</li>
     *   <li>先执行 {@code sync} 刷盘，再按序尝试 {@code svc power reboot}（正常 Android 关机流程）及底层 {@code reboot}。</li>
     * </ul>
     */
    private void performSwitchAndReboot() {
        final AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("正在切换槽位")
                .setMessage("正在切换到 B 槽并重启手机，请稍候…")
                .setCancelable(false)
                .show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                final ExecResult res = runSu(
                        "if [ -x /vendor/bin/bootctl ]; then " +
                        "  /vendor/bin/bootctl set-active-boot-slot 1 || exit $?; " +
                        "else " +
                        "  bootctl set-active-boot-slot 1 || exit $?; " +
                        "fi; " +
                        "sync; " +
                        "svc power reboot || /system/bin/reboot || reboot"
                );
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (progress.isShowing()) {
                            progress.dismiss();
                        }
                        if (isFinishing()) {
                            return;
                        }
                        if (res.code != 0) {
                            showErrorDialog("切槽或重启失败 (exit=" + res.code + ")\n" + res.output);
                        } else {
                            exitApp();
                        }
                    }
                });
            }
        }).start();
    }

    /** 切槽或重启命令返回非零退出码时展示错误详情。 */
    private void showErrorDialog(String msg) {
        new AlertDialog.Builder(this)
                .setTitle("操作失败")
                .setMessage(msg)
                .setCancelable(true)
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        exitApp();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        exitApp();
                    }
                })
                .show();
    }

    /**
     * 通过 {@code su -c} 执行单条 shell 命令并同步收集全部输出。
     *
     * @param cmd 要在 root shell 中执行的命令
     * @return 退出码与合并后的 stdout/stderr 文本；若启动进程异常则返回 code = -1
     */
    private static ExecResult runSu(String cmd) {
        StringBuilder sb = new StringBuilder();
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(line);
                }
            }
            int code = p.waitFor();
            return new ExecResult(code, sb.toString());
        } catch (Exception e) {
            return new ExecResult(-1, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }
}
