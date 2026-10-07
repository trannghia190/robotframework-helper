package com.github.nghiatm.robotframeworkplugin.psi.util;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public class LogUtil {

    public static void debug(@NotNull String logMessage, String className, String functionName, @NotNull Project project) {
        // TEMP: always surface in Event Log so we can see findPythonAll /
        // multiResolve output without flipping a debug flag. Revert once
        // the multi-resolution regression is fully closed.
        String message = String.format("[%s][%s] %s", className, functionName, logMessage);
        Notifications.Bus.notify(new Notification("robotframework.helper.debug", "Debug", message, NotificationType.INFORMATION));
    }
}
