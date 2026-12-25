-- Peer sessions got "CAREER_INTERNSHIP — Mentorluk Görüşmesi" as their agenda: the request's stored category code.
-- New sessions use the category's Turkish name; rename only the agendas still exactly as generated, so an agenda
-- someone edited stays as they wrote it. A pending reschedule copied its meeting's agenda and gives it to the new
-- meeting when accepted, so proposals get the same rename.
UPDATE meeting
SET agenda = CASE agenda
    WHEN 'ACADEMIC_DEVELOPMENT — Mentorluk Görüşmesi' THEN 'Akademik Gelişim — Mentorluk Görüşmesi'
    WHEN 'CAREER_INTERNSHIP — Mentorluk Görüşmesi' THEN 'Kariyer ve Staj — Mentorluk Görüşmesi'
    WHEN 'TECHNICAL_DIGITAL — Mentorluk Görüşmesi' THEN 'Teknik ve Dijital Beceriler — Mentorluk Görüşmesi'
    WHEN 'RESEARCH_ACADEMIC_CAREER — Mentorluk Görüşmesi' THEN 'Araştırma ve Akademik Kariyer — Mentorluk Görüşmesi'
    WHEN 'ENTREPRENEURSHIP — Mentorluk Görüşmesi' THEN 'Girişimcilik ve Proje Geliştirme — Mentorluk Görüşmesi'
    WHEN 'CAMPUS_LIFE — Mentorluk Görüşmesi' THEN 'Üniversite ve Kampüs Yaşamı — Mentorluk Görüşmesi'
    WHEN 'PERSONAL_PROFESSIONAL — Mentorluk Görüşmesi' THEN 'Kişisel ve Profesyonel Beceriler — Mentorluk Görüşmesi'
    WHEN 'INTERNATIONAL — Mentorluk Görüşmesi' THEN 'Uluslararası Fırsatlar — Mentorluk Görüşmesi'
    ELSE agenda
END
WHERE agenda IN (
    'ACADEMIC_DEVELOPMENT — Mentorluk Görüşmesi',
    'CAREER_INTERNSHIP — Mentorluk Görüşmesi',
    'TECHNICAL_DIGITAL — Mentorluk Görüşmesi',
    'RESEARCH_ACADEMIC_CAREER — Mentorluk Görüşmesi',
    'ENTREPRENEURSHIP — Mentorluk Görüşmesi',
    'CAMPUS_LIFE — Mentorluk Görüşmesi',
    'PERSONAL_PROFESSIONAL — Mentorluk Görüşmesi',
    'INTERNATIONAL — Mentorluk Görüşmesi'
);

UPDATE meeting_proposal
SET agenda = CASE agenda
    WHEN 'ACADEMIC_DEVELOPMENT — Mentorluk Görüşmesi' THEN 'Akademik Gelişim — Mentorluk Görüşmesi'
    WHEN 'CAREER_INTERNSHIP — Mentorluk Görüşmesi' THEN 'Kariyer ve Staj — Mentorluk Görüşmesi'
    WHEN 'TECHNICAL_DIGITAL — Mentorluk Görüşmesi' THEN 'Teknik ve Dijital Beceriler — Mentorluk Görüşmesi'
    WHEN 'RESEARCH_ACADEMIC_CAREER — Mentorluk Görüşmesi' THEN 'Araştırma ve Akademik Kariyer — Mentorluk Görüşmesi'
    WHEN 'ENTREPRENEURSHIP — Mentorluk Görüşmesi' THEN 'Girişimcilik ve Proje Geliştirme — Mentorluk Görüşmesi'
    WHEN 'CAMPUS_LIFE — Mentorluk Görüşmesi' THEN 'Üniversite ve Kampüs Yaşamı — Mentorluk Görüşmesi'
    WHEN 'PERSONAL_PROFESSIONAL — Mentorluk Görüşmesi' THEN 'Kişisel ve Profesyonel Beceriler — Mentorluk Görüşmesi'
    WHEN 'INTERNATIONAL — Mentorluk Görüşmesi' THEN 'Uluslararası Fırsatlar — Mentorluk Görüşmesi'
    ELSE agenda
END
WHERE agenda IN (
    'ACADEMIC_DEVELOPMENT — Mentorluk Görüşmesi',
    'CAREER_INTERNSHIP — Mentorluk Görüşmesi',
    'TECHNICAL_DIGITAL — Mentorluk Görüşmesi',
    'RESEARCH_ACADEMIC_CAREER — Mentorluk Görüşmesi',
    'ENTREPRENEURSHIP — Mentorluk Görüşmesi',
    'CAMPUS_LIFE — Mentorluk Görüşmesi',
    'PERSONAL_PROFESSIONAL — Mentorluk Görüşmesi',
    'INTERNATIONAL — Mentorluk Görüşmesi'
);
