package vn.edu.onlineexam.model;

import java.time.Year;
import java.util.SortedSet;
import java.util.TreeSet;

public final class AcademicYear {
    private AcademicYear() {}

    public static SortedSet<String> options(String existing){
        int current=Year.now().getValue();
        var years=new TreeSet<String>();
        for(int y=current-5;y<=current+5;y++)years.add(y+"-"+(y+1));
        if(existing!=null && !existing.isBlank())years.add(existing);
        return years;
    }

    public static void validate(String year){
        if(!year.matches("[1-9][0-9]{3}-[1-9][0-9]{3}") ||
                Integer.parseInt(year.substring(5))!=Integer.parseInt(year.substring(0,4))+1)
            throw new IllegalArgumentException("Năm học phải gồm hai năm liên tiếp, ví dụ 2026-2027.");
    }
}