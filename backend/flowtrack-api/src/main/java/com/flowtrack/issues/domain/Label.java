package com.flowtrack.issues.domain;

import jakarta.persistence.*;

@Entity
@Table(name="labels")
public class Label {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    private Long id;
    @Column(name="project_id",nullable=false)
    private Long projectId;
    @Column(nullable=false,length=40)
    private String name;
    protected Label() {}
    public Label(Long projectId,String name){this.projectId=projectId;this.name=name;}
    public Long getId(){return id;}
    public String getName(){return name;}
}
