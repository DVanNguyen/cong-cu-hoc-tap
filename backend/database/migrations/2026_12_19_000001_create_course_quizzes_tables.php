<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    /**
     * Run the migrations.
     */
    public function up(): void
    {
        if (!Schema::hasTable('course_quizzes')) {
            Schema::create('course_quizzes', function (Blueprint $table) {
                $table->id();
                $table->foreignId('course_id')->constrained('courses')->cascadeOnDelete();
                $table->foreignId('lecture_id')->nullable()->constrained('lectures')->nullOnDelete();
                $table->string('title');
                $table->string('source_label', 160)->default('');
                $table->unsignedSmallInteger('question_count')->default(0);
                $table->unsignedInteger('attempt_count')->default(0);
                $table->unsignedTinyInteger('last_score_percent')->nullable();
                $table->unsignedTinyInteger('best_score_percent')->nullable();
                $table->unsignedSmallInteger('last_correct_count')->nullable();
                $table->timestamp('last_attempted_at')->nullable();
                $table->timestamps();

                $table->index(['course_id', 'lecture_id'], 'cq_course_lecture_idx');
            });
        }

        if (!Schema::hasTable('course_quiz_questions')) {
            Schema::create('course_quiz_questions', function (Blueprint $table) {
                $table->id();
                $table->foreignId('quiz_id')->constrained('course_quizzes')->cascadeOnDelete();
                $table->unsignedSmallInteger('order_index')->default(1);
                $table->text('question_text');
                $table->longText('options_json');
                $table->unsignedTinyInteger('correct_index')->default(0);
                $table->longText('explanation')->nullable();
                $table->integer('slide_number')->nullable();
                $table->string('difficulty_tag', 32)->default('core');
                $table->tinyInteger('last_selected_index')->nullable();
                $table->boolean('is_last_correct')->nullable();
                $table->timestamps();

                $table->index(['quiz_id', 'order_index'], 'cqq_quiz_order_idx');
            });
        }
    }

    /**
     * Reverse the migrations.
     */
    public function down(): void
    {
        Schema::dropIfExists('course_quiz_questions');
        Schema::dropIfExists('course_quizzes');
    }
};
