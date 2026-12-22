package dev.cornice.launcher.tiling;

// Il servizio che Shizuku avvia come utente shell. Solo numeri in entrata: nessun testo arriva alla shell.
interface IShellWindows {
    // Lo chiama Shizuku per chiudere il servizio: il numero lo fissa la libreria.
    void destroy() = 16777114;

    // I task aperti, una riga per task (ShellTask.line).
    String[] tasks() = 1;

    boolean resize(int taskId, int left, int top, int right, int bottom) = 2;

    // Chiude il task, come scorrerlo via dalla cronologia.
    boolean close(int taskId) = 4;

    // Se l'utente può ridimensionare la finestra trascinando i bordi.
    void setResizeable(int taskId, boolean on) = 5;

    // Mostra e nasconde i task tutti insieme, senza chiudere le app.
    void setHidden(in int[] show, in int[] hide) = 6;
}
