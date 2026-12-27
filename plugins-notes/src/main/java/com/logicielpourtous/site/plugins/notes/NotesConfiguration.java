package com.logicielpourtous.site.plugins.notes;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** Configuration du plugin « notes » : scanne uniquement son propre paquet (aucune classe du noyau). */
@Configuration
@ComponentScan("com.logicielpourtous.site.plugins.notes")
public class NotesConfiguration {

}
