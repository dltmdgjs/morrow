package com.daniel.health.morrow;

import androidx.lifecycle.ViewModel;
import com.daniel.health.morrow.data.DemoJournal;
import java.time.LocalDate;

/** Preview-only state. No credentials, personal profile or network client. */
public final class PreviewState extends ViewModel {
    public final LocalDate today = LocalDate.now();
    public final DemoJournal journal = new DemoJournal(today);
    public int tab;
    public int period = 7;
    public final int[] scroll = new int[3];
    public LocalDate selectedDay = today;
    public String intention = "건강한 습관 만들기";
}
